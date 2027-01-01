package com.yichen.mall.common.api;

/**
 * 统一响应码。段位约定：
 * 0    成功
 * 4xx  客户端错误（参数、鉴权、资源不存在）
 * 5xx  服务端错误
 * 1xxx 业务错误（各业务域自行扩展）
 */
public enum ResultCode {

    SUCCESS(0, "成功"),

    PARAM_ERROR(400, "参数错误"),
    UNAUTHORIZED(401, "未登录或凭证失效"),
    FORBIDDEN(403, "无访问权限"),
    NOT_FOUND(404, "资源不存在"),
    /** 幂等键冲突（M90）：同一键的请求正在处理中，或该键已被不同请求占用。 */
    CONFLICT(409, "请求冲突"),
    TOO_MANY_REQUESTS(429, "请求过于频繁，请稍后再试"),

    SYSTEM_ERROR(500, "系统繁忙，请稍后再试"),

    BIZ_ERROR(1000, "业务处理失败");

    private final int code;
    private final String msg;

    ResultCode(int code, String msg) {
        this.code = code;
        this.msg = msg;
    }

    public int getCode() {
        return code;
    }

    public String getMsg() {
        return msg;
    }
}
