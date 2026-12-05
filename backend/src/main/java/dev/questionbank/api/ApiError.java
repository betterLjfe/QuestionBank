package dev.questionbank.api;

public class ApiError extends RuntimeException {
    public final int status;

    public ApiError(int status, String message) {
        super(message);
        this.status = status;
    }

    public static void require(boolean condition, String message) {
        if (!condition)
            throw new ApiError(422, message);
    }
}
