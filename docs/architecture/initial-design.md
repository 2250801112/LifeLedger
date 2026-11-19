# LifeLedger 初始架构

评审稿 · 2026-11-19

## 架构选择

采用单仓库、Maven 多模块和独立 Spring Boot 进程。P0 启动 `ledger-service` 和 MySQL，验证持久化链路。MVP 加入 `user-service`、`gateway-service` 和手机 H5。V1.0 按账单导入、消费投影和通知的交付顺序接入 RabbitMQ、`analysis-service` 和 `notification-service`。

分阶段启动服务可以从第一笔账本数据开始验证数据归属。后续每加入一项跨服务依赖，都有对应的业务流程和可独立复现的验收点。

## 服务和数据归属

| 模块 | 启用阶段 | 职责 | 独占数据库与核心数据 |
| --- | --- | --- | --- |
| `ledger-service` | P0 | 管理账本、账户、分类和交易，校验所有权，V1.0 处理导入和交易事件 | `ledger_db`，账本、账户、分类、交易、幂等记录、导入任务与暂存行、Outbox |
| `user-service` | MVP | 注册、凭证校验、JWT 签发、刷新令牌轮换和撤销 | `user_db`，用户与刷新令牌 |
| `gateway-service` | MVP | H5 统一 API 入口、认证、路由及请求追踪 | 无业务数据库 |
| `analysis-service` | V1.0 | 构建消费投影和汇总，管理预算和阈值触发 | `analysis_db`，记录投影、月度及分类汇总、预算、预警去重、已处理事件、Outbox |
| `notification-service` | V1.0 | 接收预算预警并创建站内消息，提供读取和已读接口 | `notification_db`，通知和已处理事件 |

本地共用一个 MySQL 实例，每个服务使用独立数据库、数据库用户和 Flyway 迁移。跨服务数据经 HTTP 或事件交换，各服务账号只访问自己的数据库。账本服务认定账本所有权，分析服务经内部 HTTP 接口实时校验账本访问权限，权限校验不可用时返回依赖错误。JWT 可在各服务独立验证，常规记账无需请求用户服务。

```mermaid
flowchart LR
    H5["手机 H5"] --> G["gateway-service"]
    G --> U["user-service"]
    G --> L["ledger-service"]
    G --> A["analysis-service"]
    G --> N["notification-service"]
    A -->|"账本权限校验"| L
    L -->|"交易或导入事件"| MQ["RabbitMQ"]
    MQ -->|"导入任务"| L
    MQ -->|"交易事件"| A
    A -->|"预算预警"| MQ
    MQ -->|"通知消费"| N
    L --> S["MinIO 原始文件"]
```

MVP 网关用显式服务地址。服务发现和配置中心在 V1.0 治理阶段启用，接入前验证 Nacos 与 Java 11 基线的依赖和运行兼容性。Redis 随 V1.0 网关限流或具体缓存任务引入，业务幂等依赖数据库约束。

## 写入、异步处理和失败行为

**交易写入。** 服务在本地事务内校验账本、账户、分类及退款规则。新增请求的 `Idempotency-Key` 以用户、账本和操作为作用域，数据库唯一约束配合请求摘要与首次结果。相同键和请求返回首次结果，相同键与不同请求返回 `409`。修改或删除以版本号进行条件更新。退款的新增、修改、删除与原支出修改均先锁定同一原支出，再校验累计金额。金额用 `BigDecimal` 与 `DECIMAL(18,2)`，API 以十进制字符串传输。数据库统一存 UTC，边界时间以 ISO 8601 传输，统计按账本时区截取月份。

**交易事件。** V1.0 统计阶段启用交易事件，交易和 Outbox 同事务提交。发布任务租约领取待发布事件，仅在 broker Confirm 成功且无不可路由 Return 时标记已发布。超时或失败的事件保留待处理状态，通过有上限的重试和告警暴露失败。消费者把事件去重、版本校验、投影及汇总更新放在一个本地事务内，提交后再 ACK。消费重试耗尽后进入死信队列，按事件 ID 排查与重放。

**交易投影。** `ledger.transaction.changed` 事件含 `eventId`、`eventVersion`、`aggregateId`、`aggregateVersion`、事件时间及完整交易快照。快照含账本、记录、类型、金额、币种、分类、交易时间、统计月份以及删除标志。退款快照含原支出的统计月份和分类。分析服务锁定或原子更新该记录的投影版本，以旧快照扣减、以新快照增加，通过原子差额更新汇总。删除保留最高版本的墓碑。统计启用前的手工和导入交易由账本服务提供初始快照，实时事件和回填走同一套版本校验，避免覆盖更新。

**预算预警。** 分析服务在同一事务内更新统计、写入触发记录和预警 Outbox。预算范围使用可参与唯一约束的显式键，账本预算与分类预算分别编码。预警事件携带触发记录 ID 和接收人，通知服务按触发记录 ID 去重，保证重复投递只产生一条站内通知。

**账单导入。** 原始文件写入私有对象存储，账本服务随后同事务写入任务和解析 Outbox。若任务事务失败，按对象键清理孤立文件，清理失败留可追踪记录。状态从 `CREATED` → `PARSING` → `PREVIEW_READY` → `IMPORTING`，终态为 `SUCCEEDED`、`PARTIAL_FAILED` 或 `FAILED`。解析失败可直接进入 `FAILED`。格式错误逐行记录。只有解析完成并由用户确认的任务才能进入 `IMPORTING`，采用状态条件更新处理重复确认。交易和导入行结果同事务提交。统计启用后，同一事务还写入交易事件 Outbox。以任务 ID 加行号去重，可信外部交易号另按账本和来源约束。用户发起的失败行重试沿用原任务和行号。

## 工程目录

```text
LifeLedger/
├── AGENTS.md
├── pom.xml
├── lifeledger-services/
│   ├── ledger-service/        # P0
│   ├── user-service/          # MVP
│   ├── gateway-service/       # MVP
│   ├── analysis-service/      # V1.0
│   └── notification-service/  # V1.0
├── lifeledger-web/             # MVP
├── deploy/                     # P0 起按阶段加入基础设施
└── docs/
```

P0 创建根 POM、账本模块和对应的部署文件。服务可独立构建和启动，领域实体、Mapper、业务服务与迁移保留在所属模块。服务内按业务组织代码，依赖从 HTTP 接口进入应用事务和业务规则，数据访问集中在对应持久化层。共享模块在出现实际重复的基础设施代码后再评估。

## 权限与运行边界

- 对外暴露 H5 和网关业务路由。内部权限校验端点、Actuator 管理端点和中间件控制台仅供内部访问。网关和业务服务均验证签名、签发者和时效，业务服务独立校验资源归属。
- 登录使用短期 Access Token 和可轮换的 Refresh Token。H5 将 Access Token 放在内存，将刷新令牌放在 `HttpOnly` Cookie，真实 HTTPS 环境启用 `Secure`，并验证刷新入口的跨站请求防护。日志记录请求 ID、任务 ID、事件 ID 与结果码，账单正文和凭证留在受控存储。
- 本地联调使用测试数据。真实数据使用前验证 HTTPS、访问隔离、私有文件访问、日志脱敏和备份恢复。公网部署前评审当前 Spring 版本的安全维护路径，见 [开发文档](../development.md)。
