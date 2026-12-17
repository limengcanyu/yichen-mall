package com.yichen.mall.framework.web.advice;

import com.yichen.mall.common.api.R;
import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.common.exception.BizException;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 全局异常处理：业务码透传、参数校验取首个字段错误、上传超限与框架 404/405 状态码。
 */
class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void bizExceptionKeepsCodeAndMessage() {
        R<Void> r = handler.handleBizException(new BizException("库存不足"));
        assertEquals(1000, r.getCode());
        assertEquals("库存不足", r.getMsg());
    }

    @Test
    void validationPicksFirstFieldError() {
        BindingResult bindingResult = mock(BindingResult.class);
        when(bindingResult.getFieldErrors()).thenReturn(List.of(
                new FieldError("request", "skuIds", "最多结算 100 个 SKU")));
        MethodArgumentNotValidException ex =
                new MethodArgumentNotValidException(mock(MethodParameter.class), bindingResult);

        R<Void> r = handler.handleValidation(ex);

        assertEquals(ResultCode.PARAM_ERROR.getCode(), r.getCode());
        assertEquals("skuIds 最多结算 100 个 SKU", r.getMsg());
    }

    @Test
    void uploadTooLargeIsParamError() {
        R<Void> r = handler.handleUploadTooLarge(new MaxUploadSizeExceededException(5 * 1024 * 1024));
        assertEquals(ResultCode.PARAM_ERROR.getCode(), r.getCode());
        assertEquals("上传文件过大，请压缩后重试（单文件上限 5 MB）", r.getMsg());
    }

    @Test
    void methodNotSupportedKeeps405() {
        ResponseEntity<R<Void>> response =
                handler.handleHttpError(new HttpRequestMethodNotSupportedException("PATCH"));

        assertEquals(405, response.getStatusCode().value());
        assertEquals(405, response.getBody().getCode());
        assertEquals("请求方法不支持", response.getBody().getMsg());
    }

    @Test
    void unknownExceptionFallsBackToSystemError() {
        R<Void> r = handler.handleUnknown(new IllegalStateException("boom"));
        assertEquals(ResultCode.SYSTEM_ERROR.getCode(), r.getCode());
    }

    @Test
    void bizExceptionWithResultCodeKeepsItsCode() {
        BizException ex = new BizException(ResultCode.UNAUTHORIZED.getCode(), "账号不存在");

        R<Void> r = handler.handleBizException(ex);

        assertEquals(ResultCode.UNAUTHORIZED.getCode(), r.getCode());
        assertEquals("账号不存在", r.getMsg());
    }
}
