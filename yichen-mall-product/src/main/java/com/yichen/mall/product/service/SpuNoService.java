package com.yichen.mall.product.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.framework.tenant.TenantDirectory;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.mapper.SpuMapper;
import org.springframework.stereotype.Service;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 商品与规格业务编码的唯一实现（M44）。
 *
 * <p>编码是批量维护的定位键：导出给运营看、改完导入回来都靠它。三条硬规则：
 *
 * <ol>
 *   <li><b>先插后回写</b>：编码由自增 id 派生（{@code SP000100}、{@code SP000100-0007}），
 *       插入拿到 id 再回写，天然不会并发抢号；</li>
 *   <li><b>自动号段保留</b>：手填编码不得占用 {@code SP+数字} 与 {@code SP+数字-数字} 这两个形态，
 *       否则自动生成可能与手填撞车；</li>
 *   <li><b>创建后不可修改</b>：编码是外部系统（Excel、供应商对账单）的锚点，改码等于换商品。</li>
 * </ol>
 *
 * <p>唯一性由本类现查（项目惯例：不建带 {@code deleted} 的唯一索引，逻辑删两次同键会撞）。
 * 租户条件由 {@code TenantLineInnerInterceptor} 追加，这里不写 {@code tenant_id}。
 */
@Service
public class SpuNoService {

    /** 自动商品编码前缀。 */
    public static final String SPU_PREFIX = "SP";

    /**
     * 自动号段：{@code SP} + 任意位数字（{@code SP000100}、{@code SP1}、{@code SP001} 都算）。
     * <p>不限定 6 位：只要形如 SP+数字就会被当成自动码，手填一律拒绝，避免「看着像自动码实为手填」的歧义。
     */
    private static final Pattern RESERVED_SPU_NO = Pattern.compile("^SP\\d+$");

    /** 自动号段：自动商品编码 + {@code -} + 4 位以上数字（手填的其他前缀不受限）。 */
    private static final Pattern RESERVED_SKU_NO = Pattern.compile("^SP\\d+-\\d+$");

    /** 手填编码允许的字符（保存前统一转大写）。 */
    private static final Pattern CUSTOM_NO = Pattern.compile("^[A-Z0-9][A-Z0-9_-]{1,31}$");

    private static final int MAX_SPU_NO_LENGTH = 32;
    private static final int MAX_SKU_NO_LENGTH = 48;

    private final SpuMapper spuMapper;
    private final SkuMapper skuMapper;
    private final TenantDirectory tenantDirectory;

    public SpuNoService(SpuMapper spuMapper, SkuMapper skuMapper, TenantDirectory tenantDirectory) {
        this.spuMapper = spuMapper;
        this.skuMapper = skuMapper;
        this.tenantDirectory = tenantDirectory;
    }

    /** 按 SPU id 生成商品编码：{@code SP} + 6 位零填充（超过 6 位自然变长）。 */
    public String generateSpuNo(Long spuId) {
        return SPU_PREFIX + String.format("%06d", spuId);
    }

    /** 按 SKU id 生成规格编码：{@code spuNo-} + 4 位零填充（超过 4 位自然变长）。 */
    public String generateSkuNo(String spuNo, Long skuId) {
        return spuNo + "-" + String.format("%04d", skuId);
    }

    /**
     * 规范化手填编码：去空白、转大写、校验字符与长度；空串按「未填」返回 {@code null}。
     */
    public String normalizeSpuNo(String raw) {
        return normalize(raw, MAX_SPU_NO_LENGTH, RESERVED_SPU_NO, "商品编码");
    }

    /**
     * 规范化手填规格编码：同上，另需与所属商品编码同前缀。
     */
    public String normalizeSkuNo(String raw, String spuNo) {
        String no = normalize(raw, MAX_SKU_NO_LENGTH, RESERVED_SKU_NO, "规格编码");
        if (no != null && spuNo != null && !no.startsWith(spuNo + "-")) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(),
                    "规格编码必须以商品编码 " + spuNo + "- 开头：" + no);
        }
        return no;
    }

    /** 商品编码同店唯一校验；{@code excludeId} 用于更新场景排除自身。 */
    public void assertSpuNoAvailable(String spuNo, Long excludeId) {
        if (spuNo == null) {
            return;
        }
        LambdaQueryWrapper<Spu> wrapper = new LambdaQueryWrapper<Spu>().eq(Spu::getSpuNo, spuNo);
        if (excludeId != null) {
            wrapper.ne(Spu::getId, excludeId);
        }
        if (spuMapper.selectCount(wrapper) > 0) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "商品编码已存在：" + spuNo);
        }
    }

    /** 规格编码同店唯一校验。 */
    public void assertSkuNoAvailable(String skuNo, Long excludeId) {
        if (skuNo == null) {
            return;
        }
        LambdaQueryWrapper<Sku> wrapper = new LambdaQueryWrapper<Sku>().eq(Sku::getSkuNo, skuNo);
        if (excludeId != null) {
            wrapper.ne(Sku::getId, excludeId);
        }
        if (skuMapper.selectCount(wrapper) > 0) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "规格编码已存在：" + skuNo);
        }
    }

    /**
     * 确保 SPU 有编码并落库：已有则原样返回；没有则按 id 生成、条件回写（0 行表示并发已写，回查现值）。
     */
    public String ensureSpuNo(Spu spu) {
        if (spu.getSpuNo() != null && !spu.getSpuNo().isBlank()) {
            return spu.getSpuNo();
        }
        String generated = generateSpuNo(spu.getId());
        int affected = spuMapper.fillSpuNo(spu.getId(), generated);
        String finalNo = generated;
        if (affected == 0) {
            Spu latest = spuMapper.selectById(spu.getId());
            if (latest == null || latest.getSpuNo() == null || latest.getSpuNo().isBlank()) {
                throw new BizException("商品编码写入失败，请重试");
            }
            finalNo = latest.getSpuNo();
        }
        spu.setSpuNo(finalNo);
        return finalNo;
    }

    /**
     * 确保 SKU 有编码并落库；需要所属 SPU 的编码（规格编码以它为前缀）。
     */
    public String ensureSkuNo(Sku sku, String spuNo) {
        if (sku.getSkuNo() != null && !sku.getSkuNo().isBlank()) {
            return sku.getSkuNo();
        }
        String generated = generateSkuNo(spuNo, sku.getId());
        int affected = skuMapper.fillSkuNo(sku.getId(), generated);
        String finalNo = generated;
        if (affected == 0) {
            Sku latest = skuMapper.selectById(sku.getId());
            if (latest == null || latest.getSkuNo() == null || latest.getSkuNo().isBlank()) {
                throw new BizException("规格编码写入失败，请重试");
            }
            finalNo = latest.getSkuNo();
        }
        sku.setSkuNo(finalNo);
        return finalNo;
    }

    /**
     * 批量补齐空编码，返回补写条数（SPU + SKU）。
     *
     * <p>正常写入都会经过 {@link #ensureSpuNo} / {@link #ensureSkuNo}，但仍有两条旁路会留下空码：
     * 演示数据脚本（{@code scripts/demo_data.sql} 裸 INSERT）、手工修数或未来的外部同步。
     * 编码是批量维护的锚点，空码等于这批商品无法导入导出，因此在启动时补一次。
     *
     * <p><b>逐启用租户执行</b>：租户条件由插件追加，没有上下文时只会命中平台自营。
     * 只更新空码行，反复执行幂等。
     */
    public int backfillMissing() {
        int filled = 0;
        for (Long tenantId : tenantDirectory.enabledTenantIds()) {
            filled += TenantContext.call(tenantId, () -> spuMapper.backfillSpuNo() + skuMapper.backfillSkuNo());
        }
        return filled;
    }

    /** 按编码查 SPU（同店范围由租户插件保证），查不到返回 {@code null}。 */
    public Spu findByNo(String spuNo) {
        if (spuNo == null || spuNo.isBlank()) {
            return null;
        }
        return spuMapper.selectOne(new LambdaQueryWrapper<Spu>()
                .eq(Spu::getSpuNo, spuNo)
                .last("LIMIT 1"));
    }

    /** 按编码查 SKU（同店范围由租户插件保证），查不到返回 {@code null}。 */
    public Sku findSkuByNo(String skuNo) {
        if (skuNo == null || skuNo.isBlank()) {
            return null;
        }
        return skuMapper.selectOne(new LambdaQueryWrapper<Sku>()
                .eq(Sku::getSkuNo, skuNo)
                .last("LIMIT 1"));
    }

    private String normalize(String raw, int maxLength, Pattern reserved, String label) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String no = raw.trim().toUpperCase(Locale.ROOT);
        if (no.length() > maxLength) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(),
                    label + "过长，最多 " + maxLength + " 位");
        }
        if (!CUSTOM_NO.matcher(no).matches()) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(),
                    label + "只能由字母、数字、下划线和中划线组成，且以字母或数字开头：" + no);
        }
        if (reserved.matcher(no).matches()) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(),
                    label + "「" + no + "」属于系统自动号段，请换一个（自动号段由系统按 id 生成）");
        }
        return no;
    }
}
