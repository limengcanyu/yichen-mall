package com.yichen.mall.trade.service;

import com.yichen.mall.product.service.CsvCodec;
import com.yichen.mall.trade.controller.AdminOrderController;
import io.swagger.v3.oas.annotations.Operation;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 批量发货层的架构守门（静态规则，M46 设计 §6 / §11）。
 *
 * <p>与 M45 售后批量同一个动机：批量层最容易的错法就是「复制一份逻辑」。
 * 一旦在批量层重写承运商/运单号正则或直接写订单状态，预览与执行、单笔与批量就会分叉。
 * 四条规则写成测试：只依赖 {@code OrderService} + {@code CsvCodec}、不持有任何 Mapper、
 * 不声明事务（逐单事务由 {@code OrderService.ship} 提供）、三个端点注解齐全。
 */
class ShipImportServiceRulesTest {

    @Test
    void onlyDependsOnOrderServiceAndCsvCodec() {
        Constructor<?>[] constructors = ShipImportService.class.getDeclaredConstructors();
        assertEquals(1, constructors.length, "批量层只应有唯一构造器");
        Set<Class<?>> expected = new HashSet<>(Set.of(OrderService.class, CsvCodec.class));
        Class<?>[] actual = constructors[0].getParameterTypes();
        assertEquals(expected, new HashSet<>(Arrays.asList(actual)),
                "批量层只能依赖 OrderService 与 CsvCodec，不得注入 Mapper 或其他服务");
    }

    @Test
    void holdsNoMapperFields() {
        for (Field field : ShipImportService.class.getDeclaredFields()) {
            assertFalse(field.getType().getName().endsWith("Mapper"),
                    "批量层不得持有 Mapper（状态只能由 OrderService 写入）：" + field.getName());
        }
    }

    @Test
    void declaresNoTransaction() {
        assertNull(ShipImportService.class.getAnnotation(Transactional.class),
                "批量层不得加类级事务，否则一行失败会回滚整批");
        for (Method method : ShipImportService.class.getDeclaredMethods()) {
            assertNull(method.getAnnotation(Transactional.class),
                    "批量层方法不得声明事务，逐单事务由 OrderService.ship 提供：" + method.getName());
        }
    }

    @Test
    void shipEndpointsAnnotated() {
        Method template = method("shipTemplate");
        GetMapping get = template.getAnnotation(GetMapping.class);
        assertNotNull(get, "模板下载必须是 GET");
        assertEquals("/ship/import-template", get.value()[0]);
        assertOperation(template);

        Method preview = method("previewShipImport");
        PostMapping previewPost = preview.getAnnotation(PostMapping.class);
        assertNotNull(previewPost, "预览必须是 POST");
        assertEquals("/ship/import/preview", previewPost.value()[0]);
        assertOperation(preview);

        Method execute = method("importShip");
        PostMapping importPost = execute.getAnnotation(PostMapping.class);
        assertNotNull(importPost, "执行必须是 POST");
        assertEquals("/ship/import", importPost.value()[0]);
        assertOperation(execute);
    }

    private static Method method(String name) {
        return Arrays.stream(AdminOrderController.class.getDeclaredMethods())
                .filter(method -> name.equals(method.getName()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("缺少端点方法：" + name));
    }

    private static void assertOperation(Method method) {
        Operation operation = method.getAnnotation(Operation.class);
        assertNotNull(operation, method.getName() + " 必须带 @Operation");
        assertFalse(operation.summary().isBlank(), method.getName() + " 的 summary 不能为空");
        assertFalse(operation.description().isBlank(), method.getName() + " 的 description 不能为空");
        assertTrue(method.getReturnType() != void.class, method.getName() + " 必须有返回值");
    }

    /** 三个端点都与单笔发货同属管理端订单 Controller，保证鉴权分区一致（/api/admin/**）。 */
    @Test
    void endpointsLiveInAdminOrderController() {
        List<String> names = Arrays.stream(AdminOrderController.class.getDeclaredMethods())
                .map(Method::getName)
                .toList();
        assertTrue(names.containsAll(List.of("shipTemplate", "previewShipImport", "importShip")));
    }
}
