package com.yichen.mall.product.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.product.entity.SpuImage;

/**
 * 商品图片 Mapper（相册与详情图）。读写只有 {@code SpuImageService} 一处，不在此拼业务 SQL。
 */
public interface SpuImageMapper extends BaseMapper<SpuImage> {
}
