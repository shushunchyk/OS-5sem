import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Scanner;

/**
 * Інтерфейсна частина системи:
 * - зчитує серію завдань з промпта (CLI) або в інтерактивному режимі;
 * - валідує обробники за словником HandlerRegistry;
 * - передає завдання виконавчій частині ExecutorEngine;
 * - консолідує результати функцією старіння та формує зведену статистику.
 */
public class InterfaceApp {
    private static final double AGING_ALPHA = 0.7;

    /** Акумулятор статистики сесії */
    private static class SessionStatistics {
        int totalTasks = 0;
        int fullSuccessTasks = 0;
        int partialSuccessTasks = 0;
        int failedTasks = 0;
        long totalExecutionMs = 0;

        double sumConsolidated = 0.0;
        double minConsolidated = Double.POSITIVE_INFINITY;
        double maxConsolidated = Double.NEGATIVE_INFINITY;
        int consolidatedCount = 0;

        final Map<String, Integer> handlerUsage = new LinkedHashMap<>();
        final Map<String, Integer> handlerFailures = new LinkedHashMap<>();

        void record(Protocol.TaskResponse response, Double consolidatedResult) {
            totalTasks++;
            totalExecutionMs += response.totalElapsedMs;

            int okCount = 0;
            for (Protocol.HandlerOutcome out : response.outcomes) {
                handlerUsage.merge(out.handlerName, 1, Integer::sum);
                if (out.isSuccess()) {
                    okCount++;
                } else {
                    handlerFailures.merge(out.handlerName, 1, Integer::sum);
                }
            }

            if (okCount == response.outcomes.size()) {
                fullSuccessTasks++;
            } else if (okCount > 0) {
                partialSuccessTasks++;
            } else {
                failedTasks++;
            }

            if (consolidatedResult != null) {
                consolidatedCount++;
                sumConsolidated += consolidatedResult;
                minConsolidated = Math.min(minConsolidated, consolidatedResult);
                maxConsolidated = Math.max(maxConsolidated, consolidatedResult);
            }
        }

        void printReport() {
            System.out.println("\n==================== ЗВЕДЕНА СТАТИСТИКА СЕСІЇ ====================");
            System.out.printf("Усього виконано завдань:      %d%n", totalTasks);
            System.out.printf("  - Повністю успішних:        %d%n", fullSuccessTasks);
            System.out.printf("  - Частково успішних:        %d%n", partialSuccessTasks);
            System.out.printf("  - Провалених:               %d%n", failedTasks);
            System.out.printf("Сумарний час виконання:       %d мс%n", totalExecutionMs);

            if (totalTasks > 0) {
                System.out.printf("Середній час на завдання:     %.1f мс%n", (double) totalExecutionMs / totalTasks);
            }

            if (consolidatedCount > 0) {
                System.out.printf(Locale.US, "Консолідований результат:     мін = %.4f | макс = %.4f | середнє = %.4f%n",
                        minConsolidated, maxConsolidated, sumConsolidated / consolidatedCount);
            }

            if (!handlerUsage.isEmpty()) {
                System.out.println("\nВикористання обробників зі словника:");
                for (Map.Entry<String, Integer> entry : handlerUsage.entrySet()) {
                    String name = entry.getKey();
                    int calls = entry.getValue();
                    int fails = handlerFailures.getOrDefault(name, 0);
                    System.out.printf("  * %-10s викликів: %d (збоїв: %d)%n", name, calls, fails);
                }
            }
            System.out.println("==================================================================");
        }
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.US);
        ExecutorEngine engine = new ExecutorEngine();
        SessionStatistics stats = new SessionStatistics();
        int nextTaskId = 1;

        System.out.println("=== Система паралельного виконання завдань з консолідацією (старіння, alpha = " + AGING_ALPHA + ") ===");
        printDictionary();

        // Режим 1: завдання передані безпосередньо з аргументів промпта
        if (args.length > 0) {
            System.out.println("\n[Режим пакетного виконання з аргументів промпта]");
            for (String rawTask : args) {
                Protocol.TaskRequest req = parseTask(nextTaskId, rawTask);
                if (req != null) {
                    processSingleTask(req, engine, stats);
                    nextTaskId++;
                }
            }
            stats.printReport();
            return;
        }

        // Режим 2: інтерактивний запит завдань від користувача
        System.out.println("\nФормат вводу: <число> <обробник1,обробник2,...> (наприклад: 10 square,half,invert)");
        System.out.println("Команди: 'list' — словник обробників, 'exit' або 'q' — завершення та вивід статистики.\n");

        try (Scanner scanner = new Scanner(System.in)) {
            while (true) {
                System.out.print("Завдання #" + nextTaskId + " > ");
                if (!scanner.hasNextLine()) {
                    break;
                }

                String line = scanner.nextLine().trim();
                if (line.isEmpty()) {
                    continue;
                }
                if (line.equalsIgnoreCase("exit") || line.equalsIgnoreCase("q")) {
                    break;
                }
                if (line.equalsIgnoreCase("list")) {
                    printDictionary();
                    continue;
                }

                Protocol.TaskRequest req = parseTask(nextTaskId, line);
                if (req != null) {
                    processSingleTask(req, engine, stats);
                    nextTaskId++;
                }
            }
        }

        stats.printReport();
    }

    private static void processSingleTask(Protocol.TaskRequest req, ExecutorEngine engine, SessionStatistics stats) {
        System.out.printf("-> Запуск завдання #%d: x = %.4f, обробники = %s%n",
                req.taskId, req.inputValue, req.handlers);

        // Передача параметрів в один бік -> отримання результатів у відповідь
        Protocol.TaskResponse response = engine.execute(req);

        List<Double> successfulValues = new ArrayList<>();
        for (Protocol.HandlerOutcome out : response.outcomes) {
            if (out.isSuccess()) {
                successfulValues.add(out.value);
                System.out.printf("   [OK]   %-8s -> %.6f (%d мс)%n", out.handlerName, out.value, out.elapsedMs);
            } else {
                System.out.printf("   [FAIL] %-8s -> %s (%d мс)%n", out.handlerName, out.error, out.elapsedMs);
            }
        }

        Double consolidated = consolidateWithAging(successfulValues, AGING_ALPHA);
        if (consolidated != null) {
            System.out.printf("=> Результат завдання #%d (старіння): %.6f [час: %d мс]%n%n",
                    req.taskId, consolidated, response.totalElapsedMs);
        } else {
            System.out.printf("=> Результат завдання #%d: НЕ ОБЧИСЛЕНО (усі обробники завершилися помилкою) [час: %d мс]%n%n",
                    req.taskId, response.totalElapsedMs);
        }

        stats.record(response, consolidated);
    }

    /**
     * Функція консолідації «старіння» (експоненційне згасання ваги кожного наступного результату):
     * R = sum_{i=0}^{k-1} r_i * alpha^i
     */
    private static Double consolidateWithAging(List<Double> orderedResults, double alpha) {
        if (orderedResults.isEmpty()) {
            return null;
        }
        double sum = 0.0;
        double weight = 1.0;
        for (double val : orderedResults) {
            sum += val * weight;
            weight *= alpha;
        }
        return sum;
    }

    /** Парсинг рядка вигляду "10 square,half,invert" або "10:square,half,invert" */
    private static Protocol.TaskRequest parseTask(int taskId, String raw) {
        String normalized = raw.trim().replace(':', ' ');
        String[] parts = normalized.split("\\s+", 2);
        if (parts.length < 2) {
            System.out.println("[Помилка вводу] Очікується формат: <значення> <обробник1,обробник2,...>");
            return null;
        }

        double inputValue;
        try {
            inputValue = Double.parseDouble(parts[0]);
        } catch (NumberFormatException e) {
            System.out.println("[Помилка вводу] Некоректне число: '" + parts[0] + "'");
            return null;
        }

        String[] rawHandlers = parts[1].split(",");
        List<String> handlers = new ArrayList<>();
        for (String h : rawHandlers) {
            String key = h.trim().toLowerCase();
            if (key.isEmpty()) continue;
            if (!HandlerRegistry.contains(key)) {
                System.out.println("[Помилка словника] Невідомий обробник: '" + key +
                        "'. Доступні: " + HandlerRegistry.availableNames());
                return null;
            }
            handlers.add(key);
        }

        if (handlers.isEmpty()) {
            System.out.println("[Помилка вводу] Перелік обробників порожній.");
            return null;
        }

        return new Protocol.TaskRequest(taskId, inputValue, handlers);
    }

    private static void printDictionary() {
        System.out.println("Доступні обробники зі словника:");
        for (HandlerRegistry.HandlerSpec spec : HandlerRegistry.all().values()) {
            System.out.printf("  - %-8s : %s%n", spec.name, spec.description);
        }
    }
}