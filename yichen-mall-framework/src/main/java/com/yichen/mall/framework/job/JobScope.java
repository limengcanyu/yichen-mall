package com.yichen.mall.framework.job;

/**
 * 任务执行范围（M88）。
 *
 * <p>决定 {@link JobRunner} 是「逐启用店铺切换上下文各跑一次」还是「全局跑一次」。
 */
public enum JobScope {

    /** 逐启用店铺：定时遍历全部启用店铺，手动只跑当前店铺。 */
    TENANT(1),
    /** 全局：不区分店铺（如店铺到期停用），手动只允许平台超管触发。 */
    GLOBAL(2);

    private final int code;

    JobScope(int code) {
        this.code = code;
    }

    public int getCode() {
        return code;
    }
}
