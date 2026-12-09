package com.yichen.mall.member.dto;

/**
 * 会员登录/注册响应：令牌、有效期（分钟）、会员信息，以及本次回收的游客资产数量。
 */
public class MemberLoginResponse {

    private String accessToken;

    private long expireMinutes;

    private MemberInfo member;

    /** 本次迁移的游客购物车条目数 */
    private int mergedCartLines;

    /** 本次迁移的游客历史订单数 */
    private int mergedOrders;

    public MemberLoginResponse(String accessToken, long expireMinutes, MemberInfo member) {
        this.accessToken = accessToken;
        this.expireMinutes = expireMinutes;
        this.member = member;
    }

    public String getAccessToken() {
        return accessToken;
    }

    public void setAccessToken(String accessToken) {
        this.accessToken = accessToken;
    }

    public long getExpireMinutes() {
        return expireMinutes;
    }

    public void setExpireMinutes(long expireMinutes) {
        this.expireMinutes = expireMinutes;
    }

    public MemberInfo getMember() {
        return member;
    }

    public void setMember(MemberInfo member) {
        this.member = member;
    }

    public int getMergedCartLines() {
        return mergedCartLines;
    }

    public void setMergedCartLines(int mergedCartLines) {
        this.mergedCartLines = mergedCartLines;
    }

    public int getMergedOrders() {
        return mergedOrders;
    }

    public void setMergedOrders(int mergedOrders) {
        this.mergedOrders = mergedOrders;
    }
}
