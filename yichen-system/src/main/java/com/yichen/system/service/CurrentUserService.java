package com.yichen.system.service;

import com.yichen.framework.security.LoginContext;
import org.springframework.stereotype.Service;

/**
 * 当前登录用户信息。
 */
@Service
public class CurrentUserService {

    public Long userId() {
        return LoginContext.getUserId();
    }

    public LoginContext.LoginUser currentUser() {
        return LoginContext.get();
    }
}
