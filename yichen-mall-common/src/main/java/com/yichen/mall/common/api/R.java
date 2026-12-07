package com.yichen.mall.common.api;

import java.io.Serializable;

/**
 * 统一响应结构。所有对外接口返回 {@code R<T>}。
 *
 * @param <T> 数据体类型
 */
public class R<T> implements Serializable {

    private static final long serialVersionUID = 1L;

    private Integer code;
    private String msg;
    private T data;

    public static <T> R<T> ok() {
        return build(ResultCode.SUCCESS, null);
    }

    public static <T> R<T> ok(T data) {
        return build(ResultCode.SUCCESS, data);
    }

    public static <T> R<T> fail(ResultCode resultCode) {
        return build(resultCode, null);
    }

    public static <T> R<T> fail(int code, String msg) {
        R<T> r = new R<>();
        r.code = code;
        r.msg = msg;
        return r;
    }

    private static <T> R<T> build(ResultCode resultCode, T data) {
        R<T> r = new R<>();
        r.code = resultCode.getCode();
        r.msg = resultCode.getMsg();
        r.data = data;
        return r;
    }

    public Integer getCode() {
        return code;
    }

    public void setCode(Integer code) {
        this.code = code;
    }

    public String getMsg() {
        return msg;
    }

    public void setMsg(String msg) {
        this.msg = msg;
    }

    public T getData() {
        return data;
    }

    public void setData(T data) {
        this.data = data;
    }
}
