import java.io.Serializable;
import java.util.List;

public final class Protocol {
    private Protocol() {}

    /** Параметри завдання, що передаються від інтерфейсної частини до виконавчої */
    public static class TaskRequest {
        public final int taskId;
        public final double inputValue;
        public final List<String> handlers;

        public TaskRequest(int taskId, double inputValue, List<String> handlers) {
            this.taskId = taskId;
            this.inputValue = inputValue;
            this.handlers = List.copyOf(handlers);
        }
    }

    /** Пакет відповіді від окремого процесу WorkerNode по TCP-сокету */
    public static class WorkerPacket implements Serializable {
        private static final long serialVersionUID = 1L;

        public final int invocationIndex;
        public final String handlerName;
        public final double value;
        public final long elapsedMs;
        public final String error;

        public WorkerPacket(int invocationIndex, String handlerName, double value, long elapsedMs, String error) {
            this.invocationIndex = invocationIndex;
            this.handlerName = handlerName;
            this.value = value;
            this.elapsedMs = elapsedMs;
            this.error = error;
        }

        public boolean isSuccess() {
            return error == null;
        }
    }

    /** Результат роботи одного обробника в межах відповіді виконавчої частини */
    public static class HandlerOutcome {
        public final String handlerName;
        public final Double value;
        public final long elapsedMs;
        public final String error;

        public HandlerOutcome(String handlerName, Double value, long elapsedMs, String error) {
            this.handlerName = handlerName;
            this.value = value;
            this.elapsedMs = elapsedMs;
            this.error = error;
        }

        public boolean isSuccess() {
            return error == null && value != null;
        }
    }

    /** Агрегована відповідь виконавчої частини інтерфейсній */
    public static class TaskResponse {
        public final int taskId;
        public final double inputValue;
        public final List<HandlerOutcome> outcomes;
        public final long totalElapsedMs;

        public TaskResponse(int taskId, double inputValue, List<HandlerOutcome> outcomes, long totalElapsedMs) {
            this.taskId = taskId;
            this.inputValue = inputValue;
            this.outcomes = List.copyOf(outcomes);
            this.totalElapsedMs = totalElapsedMs;
        }
    }
}