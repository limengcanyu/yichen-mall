package com.yichen.mall.common.exception;

import com.yichen.mall.common.api.ResultCode;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 业务异常：三种构造方式与错误码取值。
 */
class BizExceptionTest {

    @Test
    void messageOnlyUsesDefaultBizCode() {
        BizException e = new BizException("库存不足");

        assertEquals(ResultCode.BIZ_ERROR.getCode(), e.getCode());
        assertEquals("库存不足", e.getMessage());
    }

    @Test
    void resultCodeCopiesCodeAndMessage() {
        BizException e = new BizException(ResultCode.NOT_FOUND);

        assertEquals(ResultCode.NOT_FOUND.getCode(), e.getCode());
        assertEquals(ResultCode.NOT_FOUND.getMsg(), e.getMessage());
    }

    @Test
    void explicitCodeOverridesDefault() {
        BizException e = new BizException(ResultCode.TOO_MANY_REQUESTS.getCode(), "上传过于频繁");

        assertEquals(429, e.getCode());
        assertEquals("上传过于频繁", e.getMessage());
        assertNull(e.getCause(), "业务异常不包 cause");
    }

    @Test
    void isARuntimeException() {
        assertInstanceOf(RuntimeException.class, new BizException("x"));
    }
}
