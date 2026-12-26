package com.yichen.mall.product.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.product.dto.StocktakeRequests;
import com.yichen.mall.product.dto.StocktakeViews;
import com.yichen.mall.product.entity.StocktakeReason;
import com.yichen.mall.product.mapper.StocktakeReasonMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 盘点差异原因字典（M64）：字典是主数据、明细只存 code。
 *
 * <p>四条口径：
 * <ol>
 *   <li>只出「启用 + 适用该差异方向」的项给归因下拉，按 {@code sort_no, id} 升序；</li>
 *   <li>{@code code} 创建后不可改（改码等于历史统计换了一套键），{@code name} 可改且改名
 *       <b>即时反映到历史统计</b>——这是与 M28 售后原因「落名称快照」的有意差异；</li>
 *   <li>不提供删除，只提供启停：删行会让历史归因出现悬空编码；</li>
 *   <li>不加缓存：字典是≤几十行的小表，缓存只会让「刚建的项不出现在下拉里」成为新坑。</li>
 * </ol>
 */
@Service
public class StocktakeReasonService {

    /** 编码规则：大写字母开头，后接大写字母/数字/下划线，2~32 位。 */
    static final Pattern CODE_PATTERN = Pattern.compile("^[A-Z][A-Z0-9_]{1,31}$");

    static final int MIN_NAME = 2;
    static final int MAX_NAME = 16;
    static final int DEFAULT_SORT_NO = 10;
    static final int MAX_SORT_NO = 9999;

    private final StocktakeReasonMapper reasonMapper;

    public StocktakeReasonService(StocktakeReasonMapper reasonMapper) {
        this.reasonMapper = reasonMapper;
    }

    /** 管理端列表：含停用项，按 {@code sort_no, id} 升序；{@code direction} 非空时只留适用的项（含通用）。 */
    public List<StocktakeViews.ReasonView> list(Integer direction) {
        LambdaQueryWrapper<StocktakeReason> wrapper = new LambdaQueryWrapper<StocktakeReason>()
                .orderByAsc(StocktakeReason::getSortNo)
                .orderByAsc(StocktakeReason::getId);
        List<StocktakeViews.ReasonView> list = new ArrayList<>();
        for (StocktakeReason reason : reasonMapper.selectList(wrapper)) {
            if (direction != null && !appliesTo(directionOf(reason), direction)) {
                continue;
            }
            list.add(StocktakeViews.ReasonView.of(reason));
        }
        return list;
    }

    /** 新增：编码转大写后校验格式与占用，默认启用、排序 10、方向「通用」。 */
    @Transactional(rollbackFor = Exception.class)
    public StocktakeViews.ReasonView create(StocktakeRequests.ReasonSave request) {
        String code = requireCode(request.code());
        ensureCodeAvailable(code, null);
        StocktakeReason reason = new StocktakeReason();
        reason.setTenantId(TenantContext.getTenantId());
        reason.setCode(code);
        reason.setName(requireName(request.name()));
        reason.setDirection(request.direction() == null
                ? StocktakeReason.DIRECTION_BOTH : request.direction());
        reason.setSortNo(request.sortNo() == null ? DEFAULT_SORT_NO : request.sortNo());
        reason.setEnabled(StocktakeReason.ENABLED);
        reason.setRemark(trimToNull(request.remark()));
        reasonMapper.insert(reason);
        return StocktakeViews.ReasonView.of(requireReason(reason.getId()));
    }

    /** 编辑：{@code code} 不变（传了也不认），其余字段可改。 */
    @Transactional(rollbackFor = Exception.class)
    public StocktakeViews.ReasonView update(Long id, StocktakeRequests.ReasonSave request) {
        StocktakeReason existing = requireReason(id);
        existing.setName(requireName(request.name()));
        if (request.direction() != null) {
            existing.setDirection(request.direction());
        }
        if (request.sortNo() != null) {
            existing.setSortNo(request.sortNo());
        }
        existing.setRemark(trimToNull(request.remark()));
        reasonMapper.updateById(existing);
        return StocktakeViews.ReasonView.of(requireReason(id));
    }

    /** 启停：停用后新归因不可选，历史归因行仍按 code 展示原名。 */
    @Transactional(rollbackFor = Exception.class)
    public void updateStatus(Long id, Integer enabled) {
        StocktakeReason existing = requireReason(id);
        existing.setEnabled(enabled != null && enabled == StocktakeReason.ENABLED
                ? StocktakeReason.ENABLED : StocktakeReason.DISABLED);
        reasonMapper.updateById(existing);
    }

    /**
     * 归因校验：存在 → 启用 → 方向匹配，返回规范化（大写）编码。
     *
     * <p>三道顺序不能换：先「不存在」再「已停用」，否则刚停用的项会报「不存在」，
     * 用户会以为字典丢了。
     */
    public String resolveForAssign(String rawCode, int diff) {
        String code = normalizeCode(rawCode);
        if (code == null) {
            throw new BizException("请选择差异原因");
        }
        if (!CODE_PATTERN.matcher(code).matches()) {
            throw new BizException("差异原因不存在，请刷新后重试");
        }
        StocktakeReason reason = reasonMapper.selectOne(new LambdaQueryWrapper<StocktakeReason>()
                .eq(StocktakeReason::getCode, code)
                .last("LIMIT 1"));
        if (reason == null) {
            throw new BizException("差异原因不存在，请刷新后重试");
        }
        if (reason.getEnabled() == null || reason.getEnabled() != StocktakeReason.ENABLED) {
            throw new BizException("该差异原因已停用，请重新选择");
        }
        if (!StocktakeReason.fits(directionOf(reason), diff)) {
            throw new BizException("该差异原因不适用于"
                    + (diff > 0 ? "盘盈" : "盘亏") + "，请重新选择");
        }
        return code;
    }

    /** 全量字典（含停用），供归因汇总把 code 翻成当前名称。 */
    public List<StocktakeReason> listAll() {
        return reasonMapper.selectList(new LambdaQueryWrapper<StocktakeReason>()
                .orderByAsc(StocktakeReason::getSortNo)
                .orderByAsc(StocktakeReason::getId));
    }

    // ---------------------------------------------------------------- 内部

    /** 字典项是否适用于给定方向：通用恒适用，否则精确匹配。 */
    static boolean appliesTo(int itemDirection, int direction) {
        return itemDirection == StocktakeReason.DIRECTION_BOTH || itemDirection == direction;
    }

    private static int directionOf(StocktakeReason reason) {
        return reason.getDirection() == null
                ? StocktakeReason.DIRECTION_BOTH : reason.getDirection();
    }

    private String requireCode(String rawCode) {
        String code = normalizeCode(rawCode);
        if (code == null || !CODE_PATTERN.matcher(code).matches()) {
            throw new BizException("原因编码必填：大写字母开头，可含数字与下划线，2~32 位");
        }
        return code;
    }

    /** 编码归一：去空白转大写，空串归 null（与「不传」同义）。 */
    static String normalizeCode(String rawCode) {
        if (rawCode == null) {
            return null;
        }
        String code = rawCode.trim().toUpperCase();
        return code.isEmpty() ? null : code;
    }

    private static String requireName(String rawName) {
        String name = trimToNull(rawName);
        if (name == null || name.length() < MIN_NAME || name.length() > MAX_NAME) {
            throw new BizException("原因名称必填，" + MIN_NAME + "~" + MAX_NAME + " 字");
        }
        return name;
    }

    private void ensureCodeAvailable(String code, Long excludeId) {
        LambdaQueryWrapper<StocktakeReason> wrapper = new LambdaQueryWrapper<StocktakeReason>()
                .eq(StocktakeReason::getCode, code)
                .ne(excludeId != null, StocktakeReason::getId, excludeId);
        if (reasonMapper.selectCount(wrapper) > 0) {
            throw new BizException("原因编码已存在：" + code);
        }
    }

    private StocktakeReason requireReason(Long id) {
        StocktakeReason reason = id == null ? null : reasonMapper.selectById(id);
        if (reason == null) {
            throw new BizException("差异原因不存在，请刷新后重试");
        }
        return reason;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
