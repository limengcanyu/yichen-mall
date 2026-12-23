package com.yichen.mall.trade.service;

import com.yichen.mall.trade.controller.AdminRefundController;
import io.swagger.v3.oas.annotations.Operation;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 批量层的架构守门（静态规则，M45 设计 §7 / §11）。
 *
 * <p>批量处理最大的风险是「复制一份金额逻辑」，一旦分叉就会出现同一种售后单
 * 单笔点同意与批量点同意算出不同金额。所以四条规则写成测试：
 * 只依赖 {@code RefundService}、不持有任何 Mapper、不声明事务（逐单事务由单笔服务提供）、
 * 三个端点的注解齐全。
 */
class BatchRefundServiceRulesTest {

    @Test
    void onlyDependsOnRefundService() {
        Constructor<?>[] constructors = BatchRefundService.class.getDeclaredConstructors();
        assertEquals(1, constructors.length, "批量层只应有唯一构造器");
        for (Class<?> type : constructors[0].getParameterTypes()) {
            assertEquals(RefundService.class, type,
                    "批量层只能依赖 RefundService，不得注入 Mapper 或其他服务：" + type.getName());
        }
    }

    @Test
    void holdsNoMapperFields() {
        for (Field field : BatchRefundService.class.getDeclaredFields()) {
            assertFalse(field.getType().getName().endsWith("Mapper"),
                    "批量层不得持有 Mapper（状态只能由 RefundService 写入）：" + field.getName());
        }
    }

    @Test
    void declaresNoTransaction() {
        assertNull(BatchRefundService.class.getAnnotation(Transactional.class),
                "批量层不得加类级事务，否则一单失败会回滚整批");
        for (Method method : BatchRefundService.class.getDeclaredMethods()) {
            assertNull(method.getAnnotation(Transactional.class),
                    "批量层方法不得声明事务，逐单事务由 RefundService 提供：" + method.getName());
        }
    }

    @Test
    void batchEndpointsAnnotated() {
        List<String> names = List.of("batchApprove", "batchReject", "batchReceive");
        for (String name : names) {
            Method method = Arrays.stream(AdminRefundController.class.getDeclaredMethods())
                    .filter(m -> name.equals(m.getName()))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("缺少端点方法：" + name));
            PostMapping post = method.getAnnotation(PostMapping.class);
            assertNotNull(post, name + " 必须是 POST");
            assertTrue(post.value()[0].startsWith("/batch/"), name + " 路径应在 /batch/ 下");
            Operation operation = method.getAnnotation(Operation.class);
            assertNotNull(operation, name + " 必须带 @Operation");
            assertFalse(operation.summary().isBlank(), name + " 的 summary 不能为空");
            assertFalse(operation.description().isBlank(), name + " 的 description 不能为空");
        }
    }
}
