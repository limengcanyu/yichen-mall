package com.yichen.mall.product.service;

import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.entity.Supplier;
import com.yichen.mall.product.mapper.SupplierMapper;
import org.springframework.stereotype.Service;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 供应商业务编码的唯一实现（M57）。
 *
 * <p>规则与商品编码（M44 的 {@code SpuNoService}）同一套思路：
 *
 * <ol>
 *   <li><b>先插后回写</b>：空编码由自增 id 派生 {@code SUP0001}，插入拿到 id 再回写，天然不抢号；</li>
 *   <li><b>自动号段保留</b>：手填不得占用 {@code SUP+数字}（{@code SUP001} 也算），
 *       避免「看着像自动码实为手填」；</li>
 *   <li><b>创建后不可修改</b>：编码是供应商对账单与采购记录的锚点。</li>
 * </ol>
 *
 * <p>唯一性由 {@link SupplierService} 现查（项目惯例：不建带 {@code deleted} 的唯一索引）。
 */
@Service
public class SupplierNoService {

    /** 自动供应商编码前缀。 */
    public static final String PREFIX = "SUP";

    /** 自动号段：{@code SUP} + 任意位数字。 */
    private static final Pattern RESERVED = Pattern.compile("^SUP\\d+$");

    /** 手填编码允许的字符（保存前统一转大写）。 */
    private static final Pattern CUSTOM = Pattern.compile("^[A-Z0-9][A-Z0-9_-]{1,31}$");

    private static final int MAX_LENGTH = 32;

    private final SupplierMapper supplierMapper;

    public SupplierNoService(SupplierMapper supplierMapper) {
        this.supplierMapper = supplierMapper;
    }

    /** 按 id 生成编码：{@code SUP} + 4 位零填充（超过 4 位自然变长）。 */
    public String generate(Long id) {
        return PREFIX + String.format("%04d", id);
    }

    /** 规范化手填编码：去空白、转大写、校验字符/长度/保留号段；空串按「未填」返回 {@code null}。 */
    public String normalize(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String code = raw.trim().toUpperCase(Locale.ROOT);
        if (code.length() > MAX_LENGTH) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "供应商编码过长，最多 " + MAX_LENGTH + " 位");
        }
        if (!CUSTOM.matcher(code).matches()) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(),
                    "供应商编码只能由字母、数字、下划线和中划线组成，且以字母或数字开头：" + code);
        }
        if (RESERVED.matcher(code).matches()) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(),
                    "供应商编码「" + code + "」属于系统自动号段，请换一个（自动号段由系统按 id 生成）");
        }
        return code;
    }

    /** 确保供应商有编码并落库：已有原样返回；没有则按 id 生成、条件回写（0 行回查兜底）。 */
    public String ensureCode(Supplier supplier) {
        if (supplier.getCode() != null && !supplier.getCode().isBlank()) {
            return supplier.getCode();
        }
        String generated = generate(supplier.getId());
        int affected = supplierMapper.fillCode(supplier.getId(), generated);
        String finalCode = generated;
        if (affected == 0) {
            Supplier latest = supplierMapper.selectById(supplier.getId());
            if (latest == null || latest.getCode() == null || latest.getCode().isBlank()) {
                throw new BizException("供应商编码写入失败，请重试");
            }
            finalCode = latest.getCode();
        }
        supplier.setCode(finalCode);
        return finalCode;
    }
}
