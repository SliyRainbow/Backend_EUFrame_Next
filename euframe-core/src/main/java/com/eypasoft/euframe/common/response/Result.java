package com.eypasoft.euframe.common.response;

import lombok.Data;
import com.fasterxml.jackson.annotation.JsonInclude;

@Data
public class Result<T> {
    private Integer code; // 业务状态码：200成功，400失败
    private String message;
    private T data;
    @JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private String messageKey;

    // 成功时的构造
    public static <T> Result<T> success(T data) {
        Result<T> r = new Result<>();
        r.setCode(200);
        r.setMessage("操作成功");
        r.setData(data);
        return r;
    }

    public static <T> Result<T> success(T data, String msg) {
        Result<T> r = new Result<>();
        r.setCode(200);
        r.setMessage(msg);
        r.setData(data);
        return r;
    }

    // 失败时的构造
    public static <T> Result<T> error(String msg) {
        Result<T> r = new Result<>();
        r.setCode(400); // 业务错误统一定义为 400 (或者你可以定义枚举)
        r.setMessage(msg);
        return r;
    }

    public static <T> Result<T> error(Integer code, String msg) {
        Result<T> r = new Result<>();
        r.setCode(code);
        r.setMessage(msg);
        return r;
    }
}
