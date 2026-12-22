package com.yichen.mall.system.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.system.dto.BannerSaveRequest;
import com.yichen.mall.system.entity.SysBanner;
import com.yichen.mall.system.mapper.SysBannerMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 首页运营位：买家端只读上架项、跳转类型与目标联动、默认值、编辑删除的存在性校验。
 */
class BannerServiceTest {

    private SysBannerMapper bannerMapper;
    private BannerService service;

    @BeforeEach
    void setUp() {
        bannerMapper = mock(SysBannerMapper.class);
        service = new BannerService(bannerMapper);
    }

    private SysBanner banner(long id, String title, int status) {
        SysBanner banner = new SysBanner();
        banner.setId(id);
        banner.setTitle(title);
        banner.setSubtitle("副标题");
        banner.setLinkType("NONE");
        banner.setSort(1);
        banner.setStatus(status);
        return banner;
    }

    private BannerSaveRequest request(String title) {
        BannerSaveRequest request = new BannerSaveRequest();
        request.setTitle(title);
        return request;
    }

    @Test
    void listPublicFiltersOnSaleAndMapsPublicFields() {
        when(bannerMapper.selectList(any())).thenReturn(List.of(banner(1L, "新品上架", 1),
                banner(2L, "限时特惠", 1)));

        List<Map<String, Object>> list = service.listPublic();

        assertEquals(2, list.size());
        assertEquals("新品上架", list.get(0).get("title"));
        assertFalse(list.get(0).containsKey("status"), "买家端不该看到上下架状态");
        assertFalse(list.get(0).containsKey("sort"), "买家端不需要排序字段");
        verify(bannerMapper).selectList(any());
    }

    @Test
    void createFillsDefaults() {
        when(bannerMapper.insert(any(SysBanner.class))).thenAnswer(invocation -> {
            SysBanner saved = invocation.getArgument(0);
            saved.setId(9L);
            return 1;
        });

        Long id = service.create(request("  易用的电商底座  "));

        assertEquals(9L, id);
        ArgumentCaptor<SysBanner> captor = ArgumentCaptor.forClass(SysBanner.class);
        verify(bannerMapper).insert(captor.capture());
        SysBanner saved = captor.getValue();
        assertEquals("易用的电商底座", saved.getTitle(), "标题应去掉首尾空格");
        assertEquals("NONE", saved.getLinkType());
        assertNull(saved.getLinkTarget());
        assertEquals(0, saved.getSort());
        assertEquals(1, saved.getStatus());
        assertEquals(0L, saved.getTenantId());
    }

    @Test
    void createRejectsProductLinkWithoutTarget() {
        BannerSaveRequest request = request("去商品");
        request.setLinkType("PRODUCT");

        BizException e = assertThrows(BizException.class, () -> service.create(request));

        assertEquals("跳转商品时请选择商品", e.getMessage());
        verify(bannerMapper, never()).insert(any(SysBanner.class));
    }

    @Test
    void createClearsTargetForNoneLink() {
        BannerSaveRequest request = request("纯展示");
        request.setLinkType("NONE");
        request.setLinkTarget(1000L);

        service.create(request);

        ArgumentCaptor<SysBanner> captor = ArgumentCaptor.forClass(SysBanner.class);
        verify(bannerMapper).insert(captor.capture());
        assertNull(captor.getValue().getLinkTarget(), "不跳转时不该留下目标 ID");
    }

    @Test
    void createRejectsBlankTitle() {
        BizException e = assertThrows(BizException.class, () -> service.create(request("   ")));

        assertEquals("主标题不能为空", e.getMessage());
        verify(bannerMapper, never()).insert(any(SysBanner.class));
    }

    @Test
    void updateMissingBannerFails() {
        when(bannerMapper.selectById(404L)).thenReturn(null);

        BizException e = assertThrows(BizException.class, () -> service.update(404L, request("改个名")));

        assertEquals("运营位不存在", e.getMessage());
        verify(bannerMapper, never()).updateById(any(SysBanner.class));
    }

    @Test
    void updateRewritesFields() {
        when(bannerMapper.selectById(3L)).thenReturn(banner(3L, "旧标题", 1));
        BannerSaveRequest request = request("新标题");
        request.setLinkType("CATEGORY");
        request.setLinkTarget(100L);
        request.setStatus(0);

        service.update(3L, request);

        ArgumentCaptor<SysBanner> captor = ArgumentCaptor.forClass(SysBanner.class);
        verify(bannerMapper).updateById(captor.capture());
        SysBanner saved = captor.getValue();
        assertEquals("新标题", saved.getTitle());
        assertEquals("CATEGORY", saved.getLinkType());
        assertEquals(100L, saved.getLinkTarget());
        assertEquals(0, saved.getStatus());
    }

    @Test
    void deleteRemovesExistingBanner() {
        when(bannerMapper.selectById(5L)).thenReturn(banner(5L, "待删", 1));

        service.delete(5L);

        verify(bannerMapper).deleteById(5L);
    }

    @Test
    void listAllKeepsStatusAndSortForAdminView() {
        when(bannerMapper.selectList(any())).thenReturn(List.of(banner(1L, "已下架", 0)));

        List<Map<String, Object>> list = service.listAll();

        assertEquals(0, list.get(0).get("status"));
        assertEquals(1, list.get(0).get("sort"));
        assertEquals("已下架", list.get(0).get("title"));
    }

    @Test
    void createRejectsCategoryLinkWithoutTarget() {
        BannerSaveRequest request = request("分类位");
        request.setLinkType("CATEGORY");

        BizException e = assertThrows(BizException.class, () -> service.create(request));

        assertTrue(e.getMessage().contains("分类"), e.getMessage());
        verify(bannerMapper, never()).insert(any(SysBanner.class));
    }

    @Test
    void createRejectsUnknownLinkType() {
        BannerSaveRequest request = request("未知跳转");
        request.setLinkType("ARTICLE");

        BizException e = assertThrows(BizException.class, () -> service.create(request));

        assertTrue(e.getMessage().contains("跳转类型"), e.getMessage());
    }

    @Test
    void createRejectsUnknownStatus() {
        BannerSaveRequest request = request("状态越界");
        request.setStatus(2);

        BizException e = assertThrows(BizException.class, () -> service.create(request));

        assertTrue(e.getMessage().contains("状态"), e.getMessage());
    }

    @Test
    void deleteMissingBannerFails() {
        when(bannerMapper.selectById(8L)).thenReturn(null);

        BizException e = assertThrows(BizException.class, () -> service.delete(8L));

        assertTrue(e.getMessage().contains("运营位不存在"), e.getMessage());
        verify(bannerMapper, never()).deleteById(8L);
    }

    @Test
    void blankOptionalFieldsAreStoredAsNull() {
        BannerSaveRequest request = request("空白副标题");
        request.setSubtitle("   ");
        request.setImageUrl("");

        service.create(request);

        ArgumentCaptor<SysBanner> captor = ArgumentCaptor.forClass(SysBanner.class);
        verify(bannerMapper).insert(captor.capture());
        assertNull(captor.getValue().getSubtitle());
        assertNull(captor.getValue().getImageUrl());
    }
}
