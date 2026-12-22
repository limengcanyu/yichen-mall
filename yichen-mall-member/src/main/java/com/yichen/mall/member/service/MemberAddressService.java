package com.yichen.mall.member.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.member.dto.MemberAddressRequest;
import com.yichen.mall.member.entity.MemberAddress;
import com.yichen.mall.member.mapper.MemberAddressMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 会员收货地址。所有操作以 {@code memberId} 为边界，越权访问一律 404 语义。
 */
@Service
public class MemberAddressService {


    private final MemberAddressMapper addressMapper;

    public MemberAddressService(MemberAddressMapper addressMapper) {
        this.addressMapper = addressMapper;
    }

    /** 地址列表：默认地址置顶，其余按创建时间倒序。 */
    public List<MemberAddress> list(Long memberId) {
        return addressMapper.selectList(new LambdaQueryWrapper<MemberAddress>()
                .eq(MemberAddress::getMemberId, memberId)
                .orderByDesc(MemberAddress::getIsDefault)
                .orderByDesc(MemberAddress::getId));
    }

    public MemberAddress get(Long memberId, Long addressId) {
        MemberAddress address = addressMapper.selectById(addressId);
        if (address == null || !memberId.equals(address.getMemberId())) {
            throw new BizException(ResultCode.NOT_FOUND.getCode(), "收货地址不存在");
        }
        return address;
    }

    @Transactional(rollbackFor = Exception.class)
    public MemberAddress create(Long memberId, MemberAddressRequest request) {
        MemberAddress address = new MemberAddress();
        apply(address, request);
        address.setMemberId(memberId);
        address.setTenantId(TenantContext.getTenantId());
        boolean first = addressMapper.selectCount(new LambdaQueryWrapper<MemberAddress>()
                .eq(MemberAddress::getMemberId, memberId)) == 0;
        boolean asDefault = first || Boolean.TRUE.equals(request.getIsDefault());
        address.setIsDefault(asDefault ? 1 : 0);
        if (asDefault) {
            clearDefault(memberId, null);
        }
        addressMapper.insert(address);
        return address;
    }

    @Transactional(rollbackFor = Exception.class)
    public MemberAddress update(Long memberId, Long addressId, MemberAddressRequest request) {
        MemberAddress address = get(memberId, addressId);
        apply(address, request);
        if (Boolean.TRUE.equals(request.getIsDefault())) {
            clearDefault(memberId, addressId);
            address.setIsDefault(1);
        }
        addressMapper.updateById(address);
        return address;
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(Long memberId, Long addressId) {
        MemberAddress address = get(memberId, addressId);
        addressMapper.deleteById(addressId);
        if (Integer.valueOf(1).equals(address.getIsDefault())) {
            // 删掉默认地址后，把最新的一个补为默认，避免下单时没有可用地址
            MemberAddress next = addressMapper.selectOne(new LambdaQueryWrapper<MemberAddress>()
                    .eq(MemberAddress::getMemberId, memberId)
                    .orderByDesc(MemberAddress::getId)
                    .last("LIMIT 1"));
            if (next != null) {
                next.setIsDefault(1);
                addressMapper.updateById(next);
            }
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public MemberAddress setDefault(Long memberId, Long addressId) {
        MemberAddress address = get(memberId, addressId);
        clearDefault(memberId, addressId);
        address.setIsDefault(1);
        addressMapper.updateById(address);
        return address;
    }

    private void clearDefault(Long memberId, Long exceptId) {
        LambdaUpdateWrapper<MemberAddress> wrapper = new LambdaUpdateWrapper<MemberAddress>()
                .eq(MemberAddress::getMemberId, memberId)
                .eq(MemberAddress::getIsDefault, 1)
                .set(MemberAddress::getIsDefault, 0);
        if (exceptId != null) {
            wrapper.ne(MemberAddress::getId, exceptId);
        }
        addressMapper.update(null, wrapper);
    }

    private void apply(MemberAddress address, MemberAddressRequest request) {
        address.setReceiverName(request.getReceiverName().trim());
        address.setReceiverPhone(request.getReceiverPhone().trim());
        address.setProvince(request.getProvince().trim());
        address.setCity(request.getCity().trim());
        address.setDistrict(request.getDistrict().trim());
        address.setDetail(request.getDetail().trim());
    }
}
