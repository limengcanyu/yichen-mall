package com.yichen.mall.member.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.member.dto.MemberAddressRequest;
import com.yichen.mall.member.entity.MemberAddress;
import com.yichen.mall.member.mapper.MemberAddressMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 会员收货地址：归属校验、默认地址互斥与删除后的默认回填。
 */
@ExtendWith(MockitoExtension.class)
class MemberAddressServiceTest {

    private static final Long MEMBER_ID = 7L;

    @Mock
    private MemberAddressMapper addressMapper;

    @BeforeAll
    static void initTableMeta() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""),
                MemberAddress.class);
    }

    @Test
    void listReturnsMapperResult() {
        MemberAddress address = address(1L, 1);
        when(addressMapper.selectList(any())).thenReturn(List.of(address));

        assertEquals(1, service().list(MEMBER_ID).size());
    }

    @Test
    void getRejectsMissingOrForeignAddress() {
        when(addressMapper.selectById(1L)).thenReturn(null);
        BizException missing = assertThrows(BizException.class, () -> service().get(MEMBER_ID, 1L));
        assertEquals(ResultCode.NOT_FOUND.getCode(), missing.getCode());

        when(addressMapper.selectById(2L)).thenReturn(address(2L, 0, 99L));
        BizException foreign = assertThrows(BizException.class, () -> service().get(MEMBER_ID, 2L));
        assertEquals(ResultCode.NOT_FOUND.getCode(), foreign.getCode());
    }

    @Test
    void getReturnsOwnAddress() {
        when(addressMapper.selectById(1L)).thenReturn(address(1L, 0));

        assertEquals(1L, service().get(MEMBER_ID, 1L).getId());
    }

    @Test
    void firstAddressBecomesDefaultAndClearsOthers() {
        when(addressMapper.selectCount(any())).thenReturn(0L);

        MemberAddress created = service().create(MEMBER_ID, request(false));

        assertEquals(1, created.getIsDefault());
        assertEquals(MEMBER_ID, created.getMemberId());
        assertEquals(0L, created.getTenantId());
        assertEquals("张三", created.getReceiverName());
        verify(addressMapper).update(isNull(), any());
        verify(addressMapper).insert(created);
    }

    @Test
    void explicitDefaultOnLaterAddressClearsOthers() {
        when(addressMapper.selectCount(any())).thenReturn(2L);

        MemberAddress created = service().create(MEMBER_ID, request(true));

        assertEquals(1, created.getIsDefault());
        verify(addressMapper).update(isNull(), any());
    }

    @Test
    void nonDefaultLaterAddressKeepsExistingDefault() {
        when(addressMapper.selectCount(any())).thenReturn(2L);

        MemberAddress created = service().create(MEMBER_ID, request(null));

        assertEquals(0, created.getIsDefault());
        verify(addressMapper, never()).update(any(), any());
    }

    @Test
    void updateAsDefaultClearsOthersAndTrimsFields() {
        when(addressMapper.selectById(3L)).thenReturn(address(3L, 0));
        MemberAddressRequest request = request(true);
        request.setReceiverName("  李四  ");

        MemberAddress updated = service().update(MEMBER_ID, 3L, request);

        assertEquals("李四", updated.getReceiverName());
        assertEquals(1, updated.getIsDefault());
        verify(addressMapper).update(isNull(), any());
        verify(addressMapper).updateById(updated);
    }

    @Test
    void updateWithoutDefaultKeepsFlag() {
        when(addressMapper.selectById(3L)).thenReturn(address(3L, 0));

        MemberAddress updated = service().update(MEMBER_ID, 3L, request(null));

        assertEquals(0, updated.getIsDefault());
        verify(addressMapper, never()).update(any(), any());
        verify(addressMapper).updateById(updated);
    }

    @Test
    void deletingDefaultPromotesLatestRemaining() {
        when(addressMapper.selectById(3L)).thenReturn(address(3L, 1));
        MemberAddress next = address(2L, 0);
        when(addressMapper.selectOne(any())).thenReturn(next);

        service().delete(MEMBER_ID, 3L);

        verify(addressMapper).deleteById(3L);
        assertEquals(1, next.getIsDefault());
        verify(addressMapper).updateById(next);
    }

    @Test
    void deletingNonDefaultSkipsPromotion() {
        when(addressMapper.selectById(3L)).thenReturn(address(3L, 0));

        service().delete(MEMBER_ID, 3L);

        verify(addressMapper).deleteById(3L);
        verify(addressMapper, never()).selectOne(any());
    }

    @Test
    void deletingDefaultWithoutRemainingAddressIsNoop() {
        when(addressMapper.selectById(3L)).thenReturn(address(3L, 1));
        when(addressMapper.selectOne(any())).thenReturn(null);

        service().delete(MEMBER_ID, 3L);

        verify(addressMapper, never()).updateById(any(MemberAddress.class));
    }

    @Test
    void setDefaultClearsPreviousAndMarksTarget() {
        when(addressMapper.selectById(4L)).thenReturn(address(4L, 0));

        MemberAddress result = service().setDefault(MEMBER_ID, 4L);

        assertEquals(1, result.getIsDefault());
        verify(addressMapper).update(isNull(), any());
        ArgumentCaptor<MemberAddress> captor = ArgumentCaptor.forClass(MemberAddress.class);
        verify(addressMapper).updateById(captor.capture());
        assertEquals(1, captor.getValue().getIsDefault());
    }

    @Test
    void deleteRejectsForeignAddress() {
        when(addressMapper.selectById(9L)).thenReturn(null);

        assertThrows(BizException.class, () -> service().delete(MEMBER_ID, 9L));

        verify(addressMapper, never()).deleteById(9L);
    }

    private MemberAddressService service() {
        return new MemberAddressService(addressMapper);
    }

    private MemberAddressRequest request(Boolean isDefault) {
        MemberAddressRequest request = new MemberAddressRequest();
        request.setReceiverName("张三");
        request.setReceiverPhone("13800001111");
        request.setProvince("江苏省");
        request.setCity("无锡市");
        request.setDistrict("江阴市");
        request.setDetail("周庄镇 1 号");
        request.setIsDefault(isDefault);
        return request;
    }

    private MemberAddress address(Long id, int isDefault) {
        return address(id, isDefault, MEMBER_ID);
    }

    private MemberAddress address(Long id, int isDefault, Long memberId) {
        MemberAddress address = new MemberAddress();
        address.setId(id);
        address.setMemberId(memberId);
        address.setIsDefault(isDefault);
        return address;
    }
}
