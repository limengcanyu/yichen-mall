package com.yichen.mall.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.system.dto.BannerSaveRequest;
import com.yichen.mall.system.entity.SysBanner;
import com.yichen.mall.system.enums.BannerLinkType;
import com.yichen.mall.system.mapper.SysBannerMapper;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 首页运营位：管理端维护、买家端只读上架项。
 *
 * <p>只决定首页展示什么（文案/配图/点击去向），不涉及券、满减、秒杀等交易规则，
 * 因此与规划里 v2 的营销活动没有关系。
 */
@Service
public class BannerService {

    private static final int STATUS_ON = 1;

    private final SysBannerMapper bannerMapper;

    public BannerService(SysBannerMapper bannerMapper) {
        this.bannerMapper = bannerMapper;
    }

    /** 买家端：只返回上架项，按 sort、id 升序。 */
    public List<Map<String, Object>> listPublic() {
        LambdaQueryWrapper<SysBanner> wrapper = new LambdaQueryWrapper<SysBanner>()
                .eq(SysBanner::getStatus, STATUS_ON)
                .orderByAsc(SysBanner::getSort)
                .orderByAsc(SysBanner::getId);
        return bannerMapper.selectList(wrapper).stream().map(this::toPublicMap).toList();
    }

    /** 管理端：全部（含下架），排序与前台一致，便于对照预览顺序。 */
    public List<Map<String, Object>> listAll() {
        LambdaQueryWrapper<SysBanner> wrapper = new LambdaQueryWrapper<SysBanner>()
                .orderByAsc(SysBanner::getSort)
                .orderByAsc(SysBanner::getId);
        return bannerMapper.selectList(wrapper).stream().map(this::toAdminMap).toList();
    }

    /** 新增，返回主键。 */
    public Long create(BannerSaveRequest request) {
        SysBanner banner = new SysBanner();
        apply(banner, request);
        banner.setTenantId(TenantContext.getTenantId());
        banner.setDeleted(0);
        bannerMapper.insert(banner);
        return banner.getId();
    }

    /** 编辑；运营位不存在（或已删除）时报错。 */
    public void update(Long id, BannerSaveRequest request) {
        SysBanner banner = bannerMapper.selectById(id);
        if (banner == null) {
            throw new BizException("运营位不存在");
        }
        apply(banner, request);
        bannerMapper.updateById(banner);
    }

    /** 逻辑删除。 */
    public void delete(Long id) {
        if (bannerMapper.selectById(id) == null) {
            throw new BizException("运营位不存在");
        }
        bannerMapper.deleteById(id);
    }

    /**
     * 校验并写入可变字段。跳转类型与目标必须成对：PRODUCT/CATEGORY 要目标，
     * NONE 时把目标清空，避免留下「看起来有跳转」的脏数据。
     */
    private void apply(SysBanner banner, BannerSaveRequest request) {
        String title = request.getTitle() == null ? "" : request.getTitle().trim();
        if (title.isEmpty()) {
            throw new BizException("主标题不能为空");
        }
        BannerLinkType linkType = BannerLinkType.of(request.getLinkType());
        if (linkType == null) {
            throw new BizException("跳转类型只能是 NONE、PRODUCT 或 CATEGORY");
        }
        Long linkTarget = request.getLinkTarget();
        if (linkType == BannerLinkType.NONE) {
            linkTarget = null;
        } else if (linkTarget == null || linkTarget <= 0) {
            throw new BizException(linkType == BannerLinkType.PRODUCT
                    ? "跳转商品时请选择商品" : "跳转分类时请选择分类");
        }
        Integer status = request.getStatus() == null ? STATUS_ON : request.getStatus();
        if (status != 0 && status != STATUS_ON) {
            throw new BizException("状态只能是 1（上架）或 0（下架）");
        }
        banner.setTitle(title);
        banner.setSubtitle(trimToNull(request.getSubtitle()));
        banner.setImageUrl(trimToNull(request.getImageUrl()));
        banner.setLinkType(linkType.name());
        banner.setLinkTarget(linkTarget);
        banner.setSort(request.getSort() == null ? 0 : request.getSort());
        banner.setStatus(status);
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private Map<String, Object> toPublicMap(SysBanner banner) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", banner.getId());
        map.put("title", banner.getTitle());
        map.put("subtitle", banner.getSubtitle());
        map.put("imageUrl", banner.getImageUrl());
        map.put("linkType", banner.getLinkType());
        map.put("linkTarget", banner.getLinkTarget());
        return map;
    }

    private Map<String, Object> toAdminMap(SysBanner banner) {
        Map<String, Object> map = toPublicMap(banner);
        map.put("sort", banner.getSort());
        map.put("status", banner.getStatus());
        map.put("updatedAt", banner.getUpdatedAt());
        return map;
    }
}
