package app.resourcehub.shared.repository.base;

public final class SharedTransactionContext {

    private static final ThreadLocal<Object> CURRENT_RESOURCE = new ThreadLocal<>();

    private SharedTransactionContext() {
        throw new UnsupportedOperationException("Utility class");
    }

    public static Object currentResource() {
        return CURRENT_RESOURCE.get();
    }

    public static <T, E extends Throwable> T executeWithBoundResource(
        Object resource,
        CheckedWork<T, E> work
    ) throws E {
        Object previous = CURRENT_RESOURCE.get();
        CURRENT_RESOURCE.set(resource);
        try {
            return work.execute();
        } finally {
            if (previous == null) {
                CURRENT_RESOURCE.remove();
            } else {
                CURRENT_RESOURCE.set(previous);
            }
        }
    }

    @FunctionalInterface
    public interface CheckedWork<T, E extends Throwable> {
        T execute() throws E;
    }
}
