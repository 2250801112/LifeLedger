# LifeLedger 项目协作指南

## 项目定位和主流程

LifeLedger 是手机 H5 个人账本。交易从手工录入或确认导入进入账本，消费分析更新统计和预算，通知服务生成站内提醒。各阶段范围以需求和开发文档为准。

## 项目硬规则和领域边界

- 后端基线为 Java 11 与 Spring Boot 2.7.18。服务使用根 Maven 工程管理依赖，模块和运行依赖按阶段启用。
- 每个业务服务拥有自己的数据库和 Flyway 迁移。服务之间只经 HTTP 或业务事件交互。领域实体、Mapper 与业务规则保留在所属服务中。
- 账本服务负责交易和账本级权限。金额用 `BigDecimal` 与 `DECIMAL(18,2)`，交易时间以 UTC 保存，统计月份按账本时区计算。
- 涉及交易和异步统计时，按架构文档的本地事务、Outbox、版本化投影与去重约定实现。

## 任务路由

| 任务 | 开始前读取 |
| --- | --- |
| 产品规则、手机交互、账单导入、预算验收 | [需求文档](docs/requirements.md) |
| 服务边界、数据库权限、事件或部署拓扑 | [初始架构](docs/architecture/initial-design.md) |
| 工程初始化、版本选型、API、联调或测试 | [开发文档](docs/development.md) |

## 协作和合并

开工前执行 `git status --short`，确认现有变更和任务范围。已获授权的提交按单一任务组织，合并沿用用户指定分支，并在合并后的结果上运行相关验证。共享依赖、跨模块变更和合并结果执行全量测试。

## 验证速查

| 范围 | 命令或验收 |
| --- | --- |
| 文档 | `git diff --check`，核查新增的相对链接与跨文档约定。仓库初始化前可用 `git diff --no-index --check -- NUL <文件>`，无诊断且退出码为 `1` 表示只有新增内容 |
| 后端 | `mvn -B -ntp verify`，接口变更另走真实 HTTP 验收 |
| Compose | `docker compose -f deploy/docker-compose.yml config --quiet`，按变更范围启动并检查健康状态 |
| H5 | 在 `lifeledger-web` 运行 `npm ci` 和 `npm run build`，通过无头浏览器验收接口、控制台和手机视口 |
