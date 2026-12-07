# Changelog

本项目遵循 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/) 格式，
版本号遵循 [语义化版本](https://semver.org/lang/zh-CN/)。

## [Unreleased]

- 微信/支付宝真实支付渠道接入
- 商城前台 H5 简版

## [0.1.0] - 2026-12-05

首个开源版本。M0~M5 全部里程碑交付。

### Added

- **工程骨架**：Maven 多模块（common/framework/system/product/trade/payment/server）、
  统一响应 `R<T>`/`PageResult`、业务错误码段位、`BizException` + 全局异常处理、GitHub Actions CI
- **用户与鉴权**：JWT 登录（`/api/auth/login`）、登录拦截器 + 请求级用户上下文、初始管理员自动创建
- **商品域**：分类 CRUD 与树查询（级联删除保护）、SPU/SKU 创建/分页/详情/上下架
- **交易域**：购物车（Redis Hash，加购累加/失效清理）、结算下单（库存锁定 + 明细快照）、
  订单状态机（枚举流转校验 + 单测）、库存三段式（锁定/扣减/回补，原子条件更新防超卖）、
  订单超时自动关闭（默认 30 分钟，可配置）
- **支付域**：支付单 `oms_pay_record`（幂等确认、同订单复用待支付记录）、
  `PaymentChannel` 渠道策略接口（mock 完整实现，wechat/alipay 占位）、
  webhook 回调入口 `/api/payments/notify/{channel}`
- **管理后台前端**（yichen-mall-admin-ui）：Vue 3 + TS + Element Plus，
  登录/分类管理/商品管理（SKU 动态编辑）/订单管理（发货/取消）
- **一键部署**：Docker Compose 四服务（web:8082 nginx 反代 app:8081，mysql:13306，redis:16380），
  Maven/Node 多阶段构建，初始化 SQL 自动执行
- **文档**：面向 AI 工具的 AGENTS.md + docs/ai/ 四篇专题、VitePress 文档站、CONTRIBUTING
- **测试**：单元测试（状态机/支付域/探活）+ 功能回归脚本 `scripts/functest.py`（40 项断言）
