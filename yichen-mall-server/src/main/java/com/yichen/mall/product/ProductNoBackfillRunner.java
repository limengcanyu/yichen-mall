package com.yichen.mall.product;

import com.yichen.mall.product.service.SpuNoService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * 启动时补齐商品编码（M44）。
 *
 * <p>正常写入都经过 {@code SpuService}（先插后回写），但演示数据脚本是裸 {@code INSERT}、
 * 手工修数与未来的外部同步也可能漏码。<b>空码的商品在批量导入导出里等于没有锚点</b>，
 * 所以启动完成前补一次：只更新空码行，反复执行幂等。
 *
 * <p>失败只 warn 不阻断启动——补码是兜底，不该让商品模块的脏数据把整个服务拖住。
 */
@Component
public class ProductNoBackfillRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(ProductNoBackfillRunner.class);

    private final SpuNoService spuNoService;

    public ProductNoBackfillRunner(SpuNoService spuNoService) {
        this.spuNoService = spuNoService;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            int filled = spuNoService.backfillMissing();
            if (filled > 0) {
                log.info("商品编码补齐完成：{} 条（SPU + SKU）", filled);
            }
        } catch (Exception e) {
            log.warn("商品编码补齐失败，不阻断启动", e);
        }
    }
}
