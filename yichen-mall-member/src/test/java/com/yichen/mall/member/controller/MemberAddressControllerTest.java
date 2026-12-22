package com.yichen.mall.member.controller;

import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.framework.web.advice.GlobalExceptionHandler;
import com.yichen.mall.member.dto.MemberAddressRequest;
import com.yichen.mall.member.entity.MemberAddress;
import com.yichen.mall.member.service.MemberAddressService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 地址簿：五个端点是否把当前登录人 id 透传给服务层、请求体校验是否生效。
 */
class MemberAddressControllerTest {

    private static final String BODY = "{\"receiverName\":\"张三\",\"receiverPhone\":\"13800138000\","
            + "\"province\":\"河南省\",\"city\":\"南阳市\",\"district\":\"宛城区\","
            + "\"detail\":\"中州路 1 号\",\"isDefault\":true}";

    private MemberAddressService addressService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        addressService = mock(MemberAddressService.class);
        mvc = MockMvcBuilders.standaloneSetup(new MemberAddressController(addressService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        LoginContext.set(new LoginContext.LoginUser(5L, "13800138000", "MEMBER"));
    }

    @AfterEach
    void tearDown() {
        LoginContext.clear();
    }

    private static MemberAddress address(long id) {
        MemberAddress address = new MemberAddress();
        address.setId(id);
        address.setReceiverName("张三");
        address.setReceiverPhone("13800138000");
        return address;
    }

    @Test
    void listReturnsOwnAddresses() throws Exception {
        when(addressService.list(5L)).thenReturn(List.of(address(1L), address(2L)));

        mvc.perform(get("/api/member/addresses"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2));
    }

    @Test
    void createPassesParsedBodyToService() throws Exception {
        when(addressService.create(eq(5L), any())).thenReturn(address(9L));

        mvc.perform(post("/api/member/addresses").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(9));

        ArgumentCaptor<MemberAddressRequest> captor = ArgumentCaptor.forClass(MemberAddressRequest.class);
        verify(addressService).create(eq(5L), captor.capture());
        assertEquals("张三", captor.getValue().getReceiverName());
        assertTrue(captor.getValue().getIsDefault());
    }

    @Test
    void createRejectsBadPhone() throws Exception {
        String badPhone = BODY.replace("13800138000", "12345");

        mvc.perform(post("/api/member/addresses").contentType(MediaType.APPLICATION_JSON).content(badPhone))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));

        verify(addressService, never()).create(any(), any());
    }

    @Test
    void createRejectsMissingReceiver() throws Exception {
        String noReceiver = BODY.replace("\"张三\"", "\" \"");

        mvc.perform(post("/api/member/addresses").contentType(MediaType.APPLICATION_JSON).content(noReceiver))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void updateScopesToOneMemberAndAddressId() throws Exception {
        when(addressService.update(eq(5L), eq(3L), any())).thenReturn(address(3L));

        mvc.perform(put("/api/member/addresses/3").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(3));

        verify(addressService).update(eq(5L), eq(3L), any());
    }

    @Test
    void deleteRemovesOwnAddress() throws Exception {
        mvc.perform(delete("/api/member/addresses/3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        verify(addressService).delete(5L, 3L);
    }

    @Test
    void setDefaultReturnsAddress() throws Exception {
        MemberAddress address = address(3L);
        address.setIsDefault(1);
        when(addressService.setDefault(5L, 3L)).thenReturn(address);

        mvc.perform(put("/api/member/addresses/3/default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isDefault").value(1));

        verify(addressService).setDefault(5L, 3L);
    }
}
