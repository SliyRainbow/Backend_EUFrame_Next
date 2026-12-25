package com.eypasoft.euframe.meilisearch;

/**
 * Meilisearch 通信或协议异常。查询侧捕获后自动降级至 PostgreSQL 检索，不向终端用户暴露底层传输异常。
 */
public class MeilisearchException extends RuntimeException {
    private final int statusCode;

    public MeilisearchException(String message, int statusCode) {
        super(message);
        this.statusCode = statusCode;
    }

    public MeilisearchException(String message, Throwable cause) {
        super(message, cause);
        this.statusCode = 0;
    }

    public int statusCode() {
        return statusCode;
    }
}
