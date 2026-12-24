package com.yichen.mall.product.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.product.entity.SpuImage;
import com.yichen.mall.product.mapper.SpuImageMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 商品相册与详情图服务（M49）——图片读写的唯一实现。
 *
 * <p>两个类型共用一张表、靠 {@code type} 区分：1 相册（详情页顶部轮播）、2 详情图（长图竖排）。
 * 同一类型内按 {@code sortNo} 升序展示，**顺序即调用方数组顺序**，服务端不重排。
 *
 * <p>写入是「整组覆盖」：{@link #replace} 先做数量/地址/重复三道校验，再把旧行逻辑删掉、按顺序插新行。
 * 传 {@code null} 表示本次不动（由调用方判空后跳过），传空数组表示清空——这个区分放在
 * {@code SpuService} 里做，避免「编辑表单没带图片字段就把相册清空」。
 */
@Service
public class SpuImageService {

    /** 相册：详情页顶部轮播 */
    public static final int TYPE_ALBUM = 1;
    /** 详情图：价格区下方长图竖排 */
    public static final int TYPE_DETAIL = 2;

    /** 相册上限：H5 轮播指示点超过 9 个就看不清了 */
    public static final int MAX_ALBUM = 9;
    /** 详情图上限：长图拼版常见 10+ 张 */
    public static final int MAX_DETAIL = 20;

    /** 单条地址上限，与 {@code pms_spu_image.url} 一致 */
    private static final int MAX_URL_LENGTH = 512;

    private final SpuImageMapper spuImageMapper;

    public SpuImageService(SpuImageMapper spuImageMapper) {
        this.spuImageMapper = spuImageMapper;
    }

    /**
     * 一个商品的相册与详情图，一次查询取两类（详情页用，避免两次往返）。
     */
    public SpuImages imagesOf(Long spuId) {
        if (spuId == null) {
            return SpuImages.EMPTY;
        }
        List<SpuImage> rows = spuImageMapper.selectList(new LambdaQueryWrapper<SpuImage>()
                .eq(SpuImage::getSpuId, spuId)
                .orderByAsc(SpuImage::getType, SpuImage::getSortNo, SpuImage::getId));
        Map<Integer, List<String>> grouped = new LinkedHashMap<>();
        for (SpuImage row : rows) {
            grouped.computeIfAbsent(row.getType(), k -> new ArrayList<>()).add(row.getUrl());
        }
        return new SpuImages(
                List.copyOf(grouped.getOrDefault(TYPE_ALBUM, List.of())),
                List.copyOf(grouped.getOrDefault(TYPE_DETAIL, List.of())));
    }

    /**
     * 某一类图片（相册或详情图），按顺序返回。
     */
    public List<String> urlsOf(Long spuId, int type) {
        SpuImages images = imagesOf(spuId);
        return type == TYPE_DETAIL ? images.detailImages() : images.images();
    }

    /**
     * 整组覆盖某一类图片：校验 → 逻辑删旧行 → 按下标顺序插新行。
     *
     * <p>{@code urls} 为 {@code null} 时不动（防止编辑表单漏字段把图片清空），空数组表示清空。
     *
     * @param spuId 商品 ID
     * @param type  1 相册 / 2 详情图
     * @param urls  新的图片地址列表，顺序即展示顺序
     */
    @Transactional
    public void replace(Long spuId, int type, List<String> urls) {
        if (urls == null) {
            return;
        }
        List<String> normalized = validate(type, urls);
        spuImageMapper.delete(new LambdaQueryWrapper<SpuImage>()
                .eq(SpuImage::getSpuId, spuId)
                .eq(SpuImage::getType, type));
        Long tenantId = TenantContext.getTenantId();
        for (int i = 0; i < normalized.size(); i++) {
            SpuImage image = new SpuImage();
            image.setSpuId(spuId);
            image.setUrl(normalized.get(i));
            image.setType(type);
            image.setSortNo(i);
            image.setTenantId(tenantId);
            spuImageMapper.insert(image);
        }
    }

    /**
     * 校验并归一（去首尾空白）。公开给管理端预览与前端提示共用同一套规则与文案。
     *
     * @return 去空白后的地址列表，顺序不变
     */
    public List<String> validate(int type, List<String> urls) {
        if (urls == null) {
            return List.of();
        }
        int max = maxOf(type);
        if (urls.size() > max) {
            throw new BizException(labelOf(type) + "最多 " + max + " 张");
        }
        List<String> normalized = new ArrayList<>(urls.size());
        Set<String> seen = new HashSet<>();
        for (String raw : urls) {
            String url = raw == null ? "" : raw.trim();
            if (url.isEmpty()) {
                throw new BizException("图片地址不能为空");
            }
            if (url.length() > MAX_URL_LENGTH) {
                throw new BizException("图片地址过长（最多 " + MAX_URL_LENGTH + " 字符）");
            }
            if (!isAcceptableUrl(url)) {
                throw new BizException("图片地址需以 http://、https:// 或 / 开头");
            }
            if (!seen.add(url)) {
                throw new BizException(labelOf(type) + "内有重复图片：" + url);
            }
            normalized.add(url);
        }
        return List.copyOf(normalized);
    }

    private static boolean isAcceptableUrl(String url) {
        return url.startsWith("http://") || url.startsWith("https://") || url.startsWith("/");
    }

    private static int maxOf(int type) {
        return type == TYPE_DETAIL ? MAX_DETAIL : MAX_ALBUM;
    }

    private static String labelOf(int type) {
        return type == TYPE_DETAIL ? "详情图" : "相册";
    }

    /**
     * 一个商品的相册与详情图快照。空商品返回 {@link #EMPTY}（两个空列表），前端据此回退主图。
     */
    public record SpuImages(List<String> images, List<String> detailImages) {

        public static final SpuImages EMPTY = new SpuImages(List.of(), List.of());
    }
}
