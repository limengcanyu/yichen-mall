package com.yichen.mall.framework.audit;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 管理端写操作审计打点（M89）：标在「动钱 / 动物 / 动权限 / 动单据状态」的业务方法上。
 *
 * <p>注解只声明「这事叫什么」（模块 / 动作码 / 中文名 / 对象类型），
 * 本次具体是「哪张单、改了多少钱」由方法内写 {@link AuditContext#summary(String)} 等补齐。
 *
 * <p>约定：
 * <ul>
 *   <li>{@code action} 全局唯一、点号分层（{@code sku.cost-price}）；同一动作只标一处，避免一行操作写两条审计。</li>
 *   <li>只标业务写方法，不标查询；不标被高频调用的内部方法（如 {@code SkuStockService.adjust} 被盘点/批量复用时要看是否重复）。</li>
 *   <li>审计是旁路：写审计失败只 warn，不影响业务返回（由 {@link OperLogAspect} 保证）。</li>
 * </ul>
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface AuditAction {

    /** 模块码，见 {@link OperModules}。 */
    String module();

    /** 动作码，点号分层、全局唯一。 */
    String action();

    /** 动作中文名（落库快照）。 */
    String name();

    /** 对象类型：sku / refund / stocktake / tenant / coupon / account / job。 */
    String targetType();

    /** 摘要兜底：业务侧没写 {@code AuditContext.summary} 时用它，避免落空串。 */
    String summary() default "";
}
