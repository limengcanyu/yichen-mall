package com.yichen.mall.product.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.entity.SpuImage;
import com.yichen.mall.product.mapper.SpuImageMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 商品相册与详情图（M49）纯逻辑单测：读取分组与顺序、整组覆盖、四类校验、null 与空数组的区分。
 */
class SpuImageServiceTest {

    private SpuImageMapper spuImageMapper;
    private SpuImageService service;

    @BeforeAll
    static void initTableMeta() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, SpuImage.class);
    }

    @BeforeEach
    void setUp() {
        spuImageMapper = mock(SpuImageMapper.class);
        service = new SpuImageService(spuImageMapper);
    }

    @Test
    void emptySnapshotWhenNoRows() {
        when(spuImageMapper.selectList(any())).thenReturn(List.of());

        SpuImageService.SpuImages images = service.imagesOf(100L);

        assertEquals(List.of(), images.images());
        assertEquals(List.of(), images.detailImages());
    }

    @Test
    void nullSpuReturnsEmptyWithoutQuery() {
        SpuImageService.SpuImages images = service.imagesOf(null);

        assertEquals(List.of(), images.images());
        assertEquals(List.of(), images.detailImages());
        verifyNoInteractions(spuImageMapper);
    }

    @Test
    void groupsAlbumAndDetailKeepingOrder() {
        when(spuImageMapper.selectList(any())).thenReturn(List.of(
                row("/a1.png", SpuImageService.TYPE_ALBUM, 0),
                row("/a2.png", SpuImageService.TYPE_ALBUM, 1),
                row("/d1.png", SpuImageService.TYPE_DETAIL, 0)));

        SpuImageService.SpuImages images = service.imagesOf(100L);

        assertEquals(List.of("/a1.png", "/a2.png"), images.images());
        assertEquals(List.of("/d1.png"), images.detailImages());
        assertEquals(List.of("/a1.png", "/a2.png"), service.urlsOf(100L, SpuImageService.TYPE_ALBUM));
        assertEquals(List.of("/d1.png"), service.urlsOf(100L, SpuImageService.TYPE_DETAIL));
    }

    @Test
    void replaceDeletesOldRowsThenInsertsInOrder() {
        service.replace(100L, SpuImageService.TYPE_ALBUM, List.of("/a1.png", "/a2.png", "/a3.png"));

        verify(spuImageMapper).delete(any(Wrapper.class));
        ArgumentCaptor<SpuImage> captor = ArgumentCaptor.forClass(SpuImage.class);
        verify(spuImageMapper, times(3)).insert(captor.capture());
        List<SpuImage> inserted = captor.getAllValues();
        for (int i = 0; i < inserted.size(); i++) {
            assertEquals(100L, inserted.get(i).getSpuId());
            assertEquals(SpuImageService.TYPE_ALBUM, inserted.get(i).getType());
            assertEquals(i, inserted.get(i).getSortNo());
            assertEquals("/a" + (i + 1) + ".png", inserted.get(i).getUrl());
            assertEquals(0L, inserted.get(i).getTenantId());
        }
    }

    @Test
    void replaceNullKeepsExistingRows() {
        service.replace(100L, SpuImageService.TYPE_ALBUM, null);

        verify(spuImageMapper, never()).delete(any(Wrapper.class));
        verify(spuImageMapper, never()).insert(any(SpuImage.class));
    }

    @Test
    void replaceEmptyListClearsWithoutInsert() {
        service.replace(100L, SpuImageService.TYPE_DETAIL, List.of());

        verify(spuImageMapper).delete(any(Wrapper.class));
        verify(spuImageMapper, never()).insert(any(SpuImage.class));
    }

    @Test
    void rejectsTooManyAlbumImages() {
        List<String> urls = urls(SpuImageService.MAX_ALBUM + 1);

        BizException ex = assertThrows(BizException.class,
                () -> service.replace(100L, SpuImageService.TYPE_ALBUM, urls));

        assertEquals("相册最多 9 张", ex.getMessage());
        verify(spuImageMapper, never()).delete(any(Wrapper.class));
    }

    @Test
    void rejectsTooManyDetailImages() {
        List<String> urls = urls(SpuImageService.MAX_DETAIL + 1);

        BizException ex = assertThrows(BizException.class,
                () -> service.replace(100L, SpuImageService.TYPE_DETAIL, urls));

        assertEquals("详情图最多 20 张", ex.getMessage());
    }

    @Test
    void rejectsBlankUrl() {
        BizException ex = assertThrows(BizException.class,
                () -> service.validate(SpuImageService.TYPE_ALBUM, List.of("/a.png", "   ")));

        assertEquals("图片地址不能为空", ex.getMessage());
    }

    @Test
    void rejectsUnsupportedScheme() {
        BizException ex = assertThrows(BizException.class,
                () -> service.validate(SpuImageService.TYPE_ALBUM, List.of("ftp://a.png")));

        assertEquals("图片地址需以 http://、https:// 或 / 开头", ex.getMessage());
    }

    @Test
    void rejectsTooLongUrl() {
        String longUrl = "/" + "a".repeat(512);

        BizException ex = assertThrows(BizException.class,
                () -> service.validate(SpuImageService.TYPE_ALBUM, List.of(longUrl)));

        assertEquals("图片地址过长（最多 512 字符）", ex.getMessage());
    }

    @Test
    void rejectsDuplicateWithinGroup() {
        BizException ex = assertThrows(BizException.class,
                () -> service.validate(SpuImageService.TYPE_DETAIL, List.of("/a.png", "/a.png")));

        assertTrue(ex.getMessage().startsWith("详情图内有重复图片"));
    }

    @Test
    void trimsWhitespaceAndKeepsOrder() {
        List<String> normalized = service.validate(SpuImageService.TYPE_ALBUM,
                List.of("  /b.png ", "/a.png"));

        assertEquals(List.of("/b.png", "/a.png"), normalized);
    }

    @Test
    void acceptsHttpAndHttpsUrls() {
        List<String> normalized = service.validate(SpuImageService.TYPE_ALBUM,
                List.of("http://cdn.local/a.png", "https://cdn.local/b.jpg"));

        assertEquals(2, normalized.size());
    }

    private static SpuImage row(String url, int type, int sortNo) {
        SpuImage image = new SpuImage();
        image.setUrl(url);
        image.setType(type);
        image.setSortNo(sortNo);
        return image;
    }

    private static List<String> urls(int count) {
        List<String> list = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            list.add("/img-" + i + ".png");
        }
        return list;
    }
}
