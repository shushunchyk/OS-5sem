import java.io.ObjectOutputStream;
import java.net.Socket;

/**
 * Окремий процес ОС, який виконує один призначений обробник
 * та повертає структурований пакет результату через TCP-сокет.
 */
public class WorkerNode {
    public static void main(String[] args) {
        if (args.length < 4) {
            System.err.println("Usage: WorkerNode <port> <invocationIndex> <handlerName> <inputValue>");
            System.exit(2);
        }

        int port = Integer.parseInt(args[0]);
        int invocationIndex = Integer.parseInt(args[1]);
        String handlerName = args[2];
        double inputValue = Double.parseDouble(args[3]);

        long start = System.currentTimeMillis();

        // Імітація критичного збою процесу для перевірки відмовостійкості
        if ("crash".equals(handlerName)) {
            try {
                Thread.sleep(200);
            } catch (InterruptedException ignored) {}
            System.err.println("[WorkerNode #" + invocationIndex + "] Критичний збій процесу!");
            System.exit(1);
        }

        Protocol.WorkerPacket packet;
        HandlerRegistry.HandlerSpec spec = HandlerRegistry.get(handlerName);

        if (spec == null) {
            packet = new Protocol.WorkerPacket(
                    invocationIndex, handlerName, 0.0, 0, "Невідомий обробник: " + handlerName);
        } else {
            try {
                Thread.sleep(spec.simulatedDelayMs);
                double result = spec.function.applyAsDouble(inputValue);
                long elapsed = System.currentTimeMillis() - start;
                packet = new Protocol.WorkerPacket(invocationIndex, handlerName, result, elapsed, null);
            } catch (Exception e) {
                long elapsed = System.currentTimeMillis() - start;
                packet = new Protocol.WorkerPacket(invocationIndex, handlerName, 0.0, elapsed, e.getMessage());
            }
        }

        try (Socket socket = new Socket("localhost", port);
             ObjectOutputStream out = new ObjectOutputStream(socket.getOutputStream())) {
            out.writeObject(packet);
            out.flush();
        } catch (Exception e) {
            System.err.println("[WorkerNode #" + invocationIndex + "] Помилка відправки результату: " + e.getMessage());
            System.exit(3);
        }
    }
}