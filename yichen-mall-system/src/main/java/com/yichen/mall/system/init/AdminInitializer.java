package com.yichen.mall.system.init;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yichen.mall.system.entity.SysUser;
import com.yichen.mall.system.mapper.SysUserMapper;
import com.yichen.mall.system.service.AuthService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * 初始管理员：库中无用户时创建 admin / yichen123（仅首次，生产请立即修改密码）。
 *
 * <p>平台首个管理员必须显式置 {@code super_admin = 1}（M91）：干净库上 Flyway 先跑完
 * （{@code V67} 的「存量全部置 1」此时表还是空的），本类随后才建号，靠迁移覆盖不到，
 * 不置 1 会得到一个零权限管理员——连角色权限页都进不去。
 */
@Component
public class AdminInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminInitializer.class);

    private final SysUserMapper userMapper;
    private final AuthService authService;

    public AdminInitializer(SysUserMapper userMapper, AuthService authService) {
        this.userMapper = userMapper;
        this.authService = authService;
    }

    @Override
    public void run(org.springframework.boot.ApplicationArguments args) {
        if (userMapper.selectCount(new LambdaQueryWrapper<>()) > 0) {
            return;
        }
        SysUser admin = new SysUser();
        admin.setUsername("admin");
        admin.setPassword(authService.encodePassword("yichen123"));
        admin.setNickname("系统管理员");
        admin.setStatus(1);
        admin.setSuperAdmin(1);
        admin.setTenantId(0L);
        userMapper.insert(admin);
        log.info("已创建初始管理员 admin（默认密码 yichen123，请登录后尽快修改）");
    }
}
