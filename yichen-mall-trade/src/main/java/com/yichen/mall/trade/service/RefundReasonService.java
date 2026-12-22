package com.yichen.mall.trade.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.trade.dto.RefundReasonRequest;
import com.yichen.mall.trade.entity.RefundReason;
import com.yichen.mall.trade.mapper.RefundReasonMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 售后原因字典（M28）：字典是主数据、单据落快照。
 *
 * <p>三条口径：
 * <ol>
 *   <li>买家只看到「启用 + 适用于本次售后类型」的项，按 {@code sort_no, id} 升序；</li>
 *   <li>申请时按 {@code code} 校验存在 / 启用 / 适用，用<b>当前名称</b>写单据，字典后续改名不回刷历史；</li>
 *   <li>不提供删除，只提供启停——删行会让「按原因筛选历史」出现空洞。</li>
 * </ol>
 */
@Service
public class RefundReasonService {

    private static final int DEFAULT_SORT_NO = 999;
    private static final int DEFAULT_TYPE = 1;
    private static final int MAX_TYPE = 3;

    private final RefundReasonMapper refundReasonMapper;

    public RefundReasonService(RefundReasonMapper refundReasonMapper) {
        this.refundReasonMapper = refundReasonMapper;
    }

    /** 买家可选原因：只出启用项，按类型位过滤；{@code type} 非法按「仅退款」处理，不报错。 */
    public List<Map<String, Object>> mallList(Integer type) {
        int normalized = normalizeType(type);
        List<Map<String, Object>> list = new ArrayList<>();
        for (RefundReason reason : listAll(RefundReason.ENABLED, normalized)) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("code", reason.getCode());
            item.put("name", reason.getName());
            item.put("typeScope", reason.getTypeScope());
            item.put("sortNo", reason.getSortNo());
            list.add(item);
        }
        return list;
    }

    /** 管理端字典列表：含停用项，可按启用状态与适用类型过滤。 */
    public List<Map<String, Object>> adminList(Integer enabled, Integer type) {
        LambdaQueryWrapper<RefundReason> wrapper = new LambdaQueryWrapper<RefundReason>()
                .eq(enabled != null, RefundReason::getEnabled, enabled)
                .orderByAsc(RefundReason::getSortNo)
                .orderByAsc(RefundReason::getId);
        List<Map<String, Object>> list = new ArrayList<>();
        Integer typeFilter = type == null ? null : normalizeType(type);
        for (RefundReason reason : refundReasonMapper.selectList(wrapper)) {
            if (typeFilter != null && !RefundReason.fits(scopeOf(reason), typeFilter)) {
                continue;
            }
            list.add(toMap(reason));
        }
        return list;
    }

    /** 新增字典项：编码去空白转大写，重复报「原因编码已存在」。 */
    @Transactional
    public Map<String, Object> create(RefundReasonRequest request) {
        String code = normalizeCode(request.getCode());
        ensureCodeAvailable(code, null);
        RefundReason reason = new RefundReason();
        reason.setTenantId(TenantContext.getTenantId());
        reason.setCode(code);
        reason.setName(request.getName().trim());
        reason.setTypeScope(request.getTypeScope());
        reason.setSortNo(request.getSortNo() == null ? DEFAULT_SORT_NO : request.getSortNo());
        reason.setEnabled(RefundReason.ENABLED);
        try {
            refundReasonMapper.insert(reason);
        } catch (DuplicateKeyException e) {
            throw new BizException("原因编码已存在");
        }
        return toMap(refundReasonMapper.selectById(reason.getId()));
    }

    /** 编辑字典项：允许改编码；历史单据的 reason 快照不随之变化。 */
    @Transactional
    public Map<String, Object> update(Long id, RefundReasonRequest request) {
        RefundReason existing = requireReason(id);
        String code = normalizeCode(request.getCode());
        ensureCodeAvailable(code, id);
        existing.setCode(code);
        existing.setName(request.getName().trim());
        existing.setTypeScope(request.getTypeScope());
        if (request.getSortNo() != null) {
            existing.setSortNo(request.getSortNo());
        }
        try {
            refundReasonMapper.updateById(existing);
        } catch (DuplicateKeyException e) {
            throw new BizException("原因编码已存在");
        }
        return toMap(requireReason(id));
    }

    /** 启停：停用后买家下拉不再出现，历史单据与已提交的申请不受影响。 */
    @Transactional
    public void updateStatus(Long id, int enabled) {
        RefundReason existing = requireReason(id);
        existing.setEnabled(enabled == RefundReason.ENABLED
                ? RefundReason.ENABLED : RefundReason.DISABLED);
        refundReasonMapper.updateById(existing);
    }

    /**
     * 申请售后时解析原因：传 {@code code} 走字典校验并返回「当前名称」；
     * 不传则沿用自由文本（历史兼容路径），空文本报「请选择退款原因」。
     *
     * @return 长度为 2 的数组：[0] 原因编码（自由文本时为 null），[1] 落库的原因名称
     */
    public String[] resolveForApply(int type, String reasonCode, String reasonText) {
        String code = trimToNull(reasonCode);
        if (code == null) {
            String text = trimToNull(reasonText);
            if (text == null) {
                throw new BizException("请选择退款原因");
            }
            return new String[]{null, text};
        }
        RefundReason reason = refundReasonMapper.selectOne(new LambdaQueryWrapper<RefundReason>()
                .eq(RefundReason::getCode, code.toUpperCase())
                .last("LIMIT 1"));
        if (reason == null) {
            throw new BizException("售后原因不存在，请刷新后重试");
        }
        if (reason.getEnabled() == null || reason.getEnabled() != RefundReason.ENABLED) {
            throw new BizException("该售后原因已停用，请重新选择");
        }
        if (!RefundReason.fits(scopeOf(reason), normalizeType(type))) {
            throw new BizException("该售后原因不适用于当前售后类型");
        }
        return new String[]{reason.getCode(), reason.getName()};
    }

    private List<RefundReason> listAll(int enabled, Integer type) {
        List<RefundReason> reasons = refundReasonMapper.selectList(
                new LambdaQueryWrapper<RefundReason>()
                        .eq(RefundReason::getEnabled, enabled)
                        .orderByAsc(RefundReason::getSortNo)
                        .orderByAsc(RefundReason::getId));
        if (type == null) {
            return reasons;
        }
        List<RefundReason> filtered = new ArrayList<>();
        for (RefundReason reason : reasons) {
            if (RefundReason.fits(scopeOf(reason), type)) {
                filtered.add(reason);
            }
        }
        return filtered;
    }

    private void ensureCodeAvailable(String code, Long excludeId) {
        LambdaQueryWrapper<RefundReason> wrapper = new LambdaQueryWrapper<RefundReason>()
                .eq(RefundReason::getCode, code)
                .ne(excludeId != null, RefundReason::getId, excludeId);
        if (refundReasonMapper.selectCount(wrapper) > 0) {
            throw new BizException("原因编码已存在");
        }
    }

    private RefundReason requireReason(Long id) {
        RefundReason reason = refundReasonMapper.selectById(id);
        if (reason == null) {
            throw new BizException("售后原因不存在，请刷新后重试");
        }
        return reason;
    }

    private int normalizeType(Integer type) {
        if (type == null || type < 1 || type > MAX_TYPE) {
            return DEFAULT_TYPE;
        }
        return type;
    }

    private int scopeOf(RefundReason reason) {
        return reason.getTypeScope() == null ? RefundReason.SCOPE_ALL : reason.getTypeScope();
    }

    private String normalizeCode(String code) {
        return code == null ? "" : code.trim().toUpperCase();
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private Map<String, Object> toMap(RefundReason reason) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", reason.getId());
        map.put("code", reason.getCode());
        map.put("name", reason.getName());
        int scope = scopeOf(reason);
        map.put("typeScope", scope);
        map.put("scopeLabels", scopeLabels(scope));
        map.put("sortNo", reason.getSortNo());
        map.put("enabled", reason.getEnabled());
        map.put("updatedAt", reason.getUpdatedAt());
        return map;
    }

    /** 位掩码转中文标签，供管理端「适用类型」列展示。 */
    public static List<String> scopeLabels(int scope) {
        List<String> labels = new ArrayList<>();
        if ((scope & RefundReason.SCOPE_ONLY_REFUND) != 0) {
            labels.add("仅退款");
        }
        if ((scope & RefundReason.SCOPE_RETURN_REFUND) != 0) {
            labels.add("退货退款");
        }
        if ((scope & RefundReason.SCOPE_EXCHANGE) != 0) {
            labels.add("换货");
        }
        return labels;
    }
}
