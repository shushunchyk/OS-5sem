import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.DoubleUnaryOperator;

/**
 * Словник доступних обробників.
 * Інтерфейсна частина використовує його для валідації та підказок,
 * виконавча — для виклику відповідної функції за ключем.
 */
public final class HandlerRegistry {

    public static class HandlerSpec {
        public final String name;
        public final String description;
        public final long simulatedDelayMs;
        public final DoubleUnaryOperator function;

        public HandlerSpec(String name, String description, long simulatedDelayMs, DoubleUnaryOperator function) {
            this.name = name;
            this.description = description;
            this.simulatedDelayMs = simulatedDelayMs;
            this.function = function;
        }
    }

    private static final Map<String, HandlerSpec> REGISTRY = new LinkedHashMap<>();

    static {
        register("square", "f(x) = x^2 (квадрат числа)", 600, x -> x * x);
        register("half", "f(x) = x / 2 (половина значення)", 250, x -> x / 2.0);
        register("sqrt", "f(x) = sqrt(x) (квадратний корінь, x >= 0)", 400, x -> {
            if (x < 0) throw new ArithmeticException("Корінь з від'ємного числа: " + x);
            return Math.sqrt(x);
        });
        register("invert", "f(x) = 1 / x (обернене значення, x != 0)", 500, x -> {
            if (x == 0.0) throw new ArithmeticException("Ділення на нуль");
            return 1.0 / x;
        });
        register("log10", "f(x) = log10(x) (десятковий логарифм, x > 0)", 450, x -> {
            if (x <= 0) throw new ArithmeticException("Логарифм визначений лише для x > 0");
            return Math.log10(x);
        });
        register("sin", "f(x) = sin(x) (синус у радіанах)", 300, Math::sin);
        register("crash", "Тестовий обробник, що імітує аварійне падіння процесу", 200, x -> x);
    }

    private static void register(String name, String description, long delayMs, DoubleUnaryOperator fn) {
        REGISTRY.put(name, new HandlerSpec(name, description, delayMs, fn));
    }

    private HandlerRegistry() {}

    public static boolean contains(String name) {
        return REGISTRY.containsKey(name);
    }

    public static HandlerSpec get(String name) {
        return REGISTRY.get(name);
    }

    public static Set<String> availableNames() {
        return Collections.unmodifiableSet(REGISTRY.keySet());
    }

    public static Map<String, HandlerSpec> all() {
        return Collections.unmodifiableMap(REGISTRY);
    }
}