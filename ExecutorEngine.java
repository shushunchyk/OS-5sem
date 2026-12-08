import java.io.File;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Виконавча частина системи.
 * Отримує параметри завдання, запускає ізольовані процеси WorkerNode для кожного
 * обробника, збирає відповіді через сокети та контролює таймаути й падіння процесів.
 */
public class ExecutorEngine {
    private static final long TASK_TIMEOUT_MS = 8000;
    private static final int SOCKET_POLL_MS = 150;

    public Protocol.TaskResponse execute(Protocol.TaskRequest request) {
        long taskStart = System.currentTimeMillis();
        int count = request.handlers.size();

        Map<Integer, Protocol.WorkerPacket> packets = new ConcurrentHashMap<>();
        List<Process> processes = new ArrayList<>(count);
        ExecutorService ioPool = Executors.newCachedThreadPool();

        try (ServerSocket serverSocket = new ServerSocket(0)) {
            serverSocket.setSoTimeout(SOCKET_POLL_MS);
            int port = serverSocket.getLocalPort();

            // 1. Запуск процесів-воркерів для кожного обробника
            for (int i = 0; i < count; i++) {
                String handlerName = request.handlers.get(i);
                Process p = spawnWorker(port, i, handlerName, request.inputValue);
                processes.add(p);
            }

            // 2. Фоновий прийом пакетів від воркерів
            Future<?> acceptor = ioPool.submit(() -> {
                while (!Thread.currentThread().isInterrupted() && packets.size() < count) {
                    try {
                        Socket client = serverSocket.accept();
                        ioPool.submit(() -> handleConnection(client, packets));
                    } catch (SocketTimeoutException ignored) {
                        // Перевіряємо умову циклу далі
                    } catch (IOException e) {
                        break;
                    }
                }
            });

            // 3. Моніторинг завершення, падінь процесів і таймауту
            while (packets.size() < count) {
                if (System.currentTimeMillis() - taskStart > TASK_TIMEOUT_MS) {
                    for (int i = 0; i < count; i++) {
                        int idx = i;
                        packets.computeIfAbsent(idx, k -> new Protocol.WorkerPacket(
                                idx, request.handlers.get(idx), 0.0, TASK_TIMEOUT_MS, "Перевищено таймаут очікування"));
                    }
                    break;
                }

                // Якщо процес помер без відправки пакета — фіксуємо збій одразу, не чекаючи таймауту
                for (int i = 0; i < count; i++) {
                    if (!packets.containsKey(i)) {
                        Process p = processes.get(i);
                        if (!p.isAlive()) {
                            int idx = i;
                            long elapsed = System.currentTimeMillis() - taskStart;
                            packets.computeIfAbsent(idx, k -> new Protocol.WorkerPacket(
                                    idx,
                                    request.handlers.get(idx),
                                    0.0,
                                    elapsed,
                                    "Аварійне завершення процесу (exit code " + p.exitValue() + ")"));
                        }
                    }
                }

                Thread.sleep(50);
            }

            acceptor.cancel(true);
        } catch (Exception e) {
            for (int i = 0; i < count; i++) {
                int idx = i;
                packets.computeIfAbsent(idx, k -> new Protocol.WorkerPacket(
                        idx, request.handlers.get(idx), 0.0, 0, "Внутрішня помилка виконавця: " + e.getMessage()));
            }
        } finally {
            for (Process p : processes) {
                if (p.isAlive()) {
                    p.destroyForcibly();
                }
            }
            ioPool.shutdownNow();
        }

        // 4. Формування відповіді у строгому порядку запиту
        List<Protocol.HandlerOutcome> orderedOutcomes = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            Protocol.WorkerPacket pkt = packets.get(i);
            if (pkt != null && pkt.isSuccess()) {
                orderedOutcomes.add(new Protocol.HandlerOutcome(pkt.handlerName, pkt.value, pkt.elapsedMs, null));
            } else {
                String err = (pkt != null) ? pkt.error : "Відповідь не отримана";
                long elapsed = (pkt != null) ? pkt.elapsedMs : 0;
                orderedOutcomes.add(new Protocol.HandlerOutcome(request.handlers.get(i), null, elapsed, err));
            }
        }

        long totalElapsed = System.currentTimeMillis() - taskStart;
        return new Protocol.TaskResponse(request.taskId, request.inputValue, orderedOutcomes, totalElapsed);
    }

    private void handleConnection(Socket client, Map<Integer, Protocol.WorkerPacket> packets) {
        try (Socket socket = client;
             ObjectInputStream in = new ObjectInputStream(socket.getInputStream())) {
            Protocol.WorkerPacket packet = (Protocol.WorkerPacket) in.readObject();
            packets.putIfAbsent(packet.invocationIndex, packet);
        } catch (Exception ignored) {
            // Обробляється через перевірку !p.isAlive() у головному циклі
        }
    }

    private Process spawnWorker(int port, int index, String handlerName, double inputValue) throws IOException {
        String javaBin = System.getProperty("java.home") + File.separator + "bin" + File.separator + "java";
        String classpath = System.getProperty("java.class.path");

        ProcessBuilder pb = new ProcessBuilder(
                javaBin, "-cp", classpath, "WorkerNode",
                String.valueOf(port),
                String.valueOf(index),
                handlerName,
                String.valueOf(inputValue)
        );
        pb.redirectError(ProcessBuilder.Redirect.INHERIT);
        return pb.start();
    }
}