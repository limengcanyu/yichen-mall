package com.yichen.mall.framework.web.advice;

import com.yichen.mall.common.api.R;
import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.common.exception.BizException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.ErrorResponse;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * 全局异常处理：业务异常按业务码返回，未知异常统一降级为系统错误，避免堆栈泄露。
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(BizException.class)
    public R<Void> handleBizException(BizException e) {
        log.warn("业务异常: code={}, msg={}", e.getCode(), e.getMessage());
        return R.fail(e.getCode(), e.getMessage());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public R<Void> handleValidation(MethodArgumentNotValidException e) {
        String msg = e.getBindingResult().getFieldErrors().stream()
                .findFirst()
                .map(f -> f.getField() + " " + f.getDefaultMessage())
                .orElse(ResultCode.PARAM_ERROR.getMsg());
        return R.fail(ResultCode.PARAM_ERROR.getCode(), msg);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public R<Void> handleUploadTooLarge(MaxUploadSizeExceededException e) {
        log.warn("上传文件超过容器限制: {}", e.getMessage());
        return R.fail(ResultCode.PARAM_ERROR.getCode(), "上传文件过大，请压缩后重试（单文件上限 5 MB）");
    }

    /**
     * 框架级 HTTP 错误（404/405 等）返回真实的 HTTP 状态码，而不是被兜底成 200 + code 500。
     *
     * <p>列举常见框架异常的基类：{@link NoHandlerFoundException}、
     * {@link NoResourceFoundException}（Spring 6.1+ 静态资源/无路由）、
     * {@link HttpRequestMethodNotSupportedException}。这些类均实现 Spring 6 的
     * {@link ErrorResponse}，从中读取真实状态码。更具体的异常（如参数校验、
     * 上传超限）由各自 handler 优先处理，不受影响。业务异常 {@link BizException}
     * 不在此列，仍走上面的处理，响应格式保持不变。
     */
    @ExceptionHandler({
            NoHandlerFoundException.class,
            NoResourceFoundException.class,
            HttpRequestMethodNotSupportedException.class
    })
    public ResponseEntity<R<Void>> handleHttpError(Exception e) {
        HttpStatusCode httpStatus = (e instanceof ErrorResponse er) ? er.getStatusCode() : HttpStatus.NOT_FOUND;
        int status = httpStatus.value();
        String msg = switch (status) {
            case 404 -> ResultCode.NOT_FOUND.getMsg();
            case 405 -> "请求方法不支持";
            default -> "请求错误";
        };
        return ResponseEntity.status(httpStatus).body(R.fail(status, msg));
    }

    @ExceptionHandler(Exception.class)
    public R<Void> handleUnknown(Exception e) {
        log.error("系统异常", e);
        return R.fail(ResultCode.SYSTEM_ERROR);
    }
}
