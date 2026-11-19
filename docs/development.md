# LifeLedger 开发文档

评审稿 · 2026-11-19

业务规则见 [需求文档](requirements.md)，模块、数据权限和事件机制见 [初始架构](architecture/initial-design.md)。

## 本机及依赖基线

| 组件 | 版本或选型 | 证据与启用时机 |
| --- | --- | --- |
| Java / Maven | Java `11`、Maven 3.9.x，编译目标 `release=11` | 本机 `java`、`javac` 均为 `11.0.31`，`mvn` 为 `3.9.16` 且使用同一 Java 版本 |
| Spring Boot | `2.7.18`，根 POM 用 `spring-boot-starter-parent` | 本机 Maven 缓存有 parent POM 和框架 JAR。P0 验证依赖解析、编译与启动。[Spring Boot 2.7.18 系统要求](https://docs.spring.io/spring-boot/docs/2.7.18/reference/html/getting-started.html#getting-started.system-requirements) |
| 持久化 | MySQL 8、MyBatis-Plus `3.5.18` 的 Boot 2 Starter、Flyway 与 MySQL Connector/J | P0 验证 `com.baomidou:mybatis-plus-boot-starter`、Boot 管理的 `flyway-core`、`flyway-mysql` 和 `com.mysql:mysql-connector-j`，通过后固定 MySQL 镜像版本。[MyBatis-Plus 安装说明](https://baomidou.com/getting-started/install/) |
| Spring Cloud | `2021.0.9` BOM，Gateway 随 MVP 接入，OpenFeign 随账本权限远程调用接入 | Spring 官方确认与 Boot `2.7.18` 兼容，本机默认 Maven 缓存里尚无该 BOM。[Spring Cloud 2021.0.9 发布说明](https://spring.io/blog/2023/12/20/spring-cloud-2021-0-9-aka-jubilee-is-now-available/) |
| 注册和配置 | Spring Cloud Alibaba + Nacos，V1.0 版本待联调确认 | Alibaba 的 2021.x 官方表以 Boot `2.6.13` 和 Cloud `2021.0.5` 为基线。选取候选客户端与 Nacos 服务端，实际验证依赖树、注册发现、配置和 Gateway 路由，再锁定版本。[Spring Cloud Alibaba 2021.x 版本说明](https://sca.aliyun.com/en/docs/2021/overview/version-explain/) |
| 异步与缓存 | Spring AMQP + RabbitMQ、MinIO、Redis | V1.0 账单导入先接 RabbitMQ 和 MinIO，Redis 随限流或已定义的缓存场景接入。各阶段在 Compose 中锁定验收版本 |
| 测试与观测 | JUnit 5、Testcontainers、Actuator、Micrometer | P0 从真实 MySQL 持久化与健康检查起步。Testcontainers 版本在 Java 11 与本机 Docker API 实测后锁定 |
| 手机 H5 | Vue 3、TypeScript、Vant，统计页面加 ECharts | 本机有 Node `22.20.0` 和 npm `10.9.3`。MVP 解析前端依赖后提交锁文件 |
| 容器 | Docker Compose | 本机 CLI 可执行，Docker `29.6.2`、Compose `5.3.1`。设计阶段 `docker info` 未连接上引擎，P0 启动前先确认 Docker Desktop 引擎可用 |

Java 11 是本地开发约束。Spring Boot `2.7.18` 是 2.x 的最后一个开源支持版本，Spring Cloud `2021.0.x` 开源系列也已结束维护。此基线用于本地开发和验证。公网部署前需要评审受支持的运行栈或有效的厂商安全维护方案。[Spring Boot 2.7.18 发布说明](https://spring.io/blog/2023/11/23/spring-boot-2-7-18-available-now/) [Spring Cloud 2021.0.9 发布说明](https://spring.io/blog/2023/12/20/spring-cloud-2021-0-9-aka-jubilee-is-now-available/)

## 交付顺序

| 阶段 | 实施内容 | 完成条件 |
| --- | --- | --- |
| P0 基础工程 | 初始化 Git 和 Maven 聚合工程，搭建 `ledger-service`、MySQL Compose、Flyway、Actuator 和错误响应，提供一个真实账本创建接口 | Java 11 下 `mvn -B -ntp verify` 通过。应用可启动，Flyway 完成迁移，HTTP 创建账本后可查到实际 MySQL 记录，未认证和参数错误用例返回预期状态 |
| MVP 个人记账 | `user-service` 注册、登录和刷新，Gateway 路由和鉴权，账本、账户、分类和手动收支，手机 H5 | 手机尺寸浏览器能登录、记账、查询和编辑流水，重复提交只入库一次，跨用户请求被拒绝 |
| V1.0 账单导入 | CSV 解析、MinIO 私有文件、任务状态和预览、RabbitMQ 异步处理、分批写入与恢复 | 一份脱敏测试文件可预览、确认并入账，重复确认或中途重启后入库结果一致，坏行可追踪 |
| V1.0 统计和预警 | 交易 Outbox、RabbitMQ 投影、历史回填、报告、预算和站内通知 | 导入和手工交易进入同一统计链路。重复、乱序及删除事件处理正确，MQ 恢复后事件可补发，阈值通知按规则去重 |
| V1.0 服务治理 | Nacos 兼容验证与接入、网关和依赖故障检查、按需接入 Redis、Compose 联调 | 复现注册、配置和网关路由，通过账本权限调用失败、消息中断和重启的验收，记录实际验证组合 |

P0 的首条链路为 `POST /api/v1/ledgers` → `ledger-service` → `ledger_db.ledger_book`。创建时使用经签名校验的登录身份作为所有者。P0 集成测试用测试范围内的临时密钥签发 JWT，覆盖真实 HTTP、迁移和数据库写入。MVP 接入用户服务签发的 JWT。P0 只需真实的账本表，交易、导入和统计相关迁移随各阶段新增。

## API 约定和首批接口

统一公开前缀为 `/api/v1`。网关在新增模块时显式注册路由。成功响应使用 HTTP 状态和业务响应体，创建返回 `201`，异步任务受理返回 `202`。失败响应统一提供 `code`、`message`、`requestId`，参数错误可附字段信息。

| 阶段 | 服务 | 接口 |
| --- | --- | --- |
| P0 | Ledger | `POST /api/v1/ledgers` 创建账本 |
| MVP | User | `POST /api/v1/auth/register`、`POST /api/v1/auth/login`、`POST /api/v1/auth/refresh` |
| MVP | Ledger | `GET /api/v1/ledgers`，`/api/v1/ledgers/{ledgerId}/accounts` 和 `/categories`，`GET/POST /api/v1/ledgers/{ledgerId}/records`，`PUT/DELETE /api/v1/records/{recordId}` |
| V1.0 | Ledger | `POST /api/v1/ledgers/{ledgerId}/imports`，`GET /api/v1/imports/{taskId}`，`GET /api/v1/imports/{taskId}/preview`，`POST /api/v1/imports/{taskId}/confirm` 和 `/retry` |
| V1.0 | Analysis | `GET /api/v1/ledgers/{ledgerId}/overview` 和 `/statistics`，`GET/POST /api/v1/ledgers/{ledgerId}/budgets`，`PUT /api/v1/ledgers/{ledgerId}/budgets/{budgetId}` |
| V1.0 | Notification | `GET /api/v1/notifications`，`PATCH /api/v1/notifications/{notificationId}` 标记已读 |

无效请求为 `400`，未认证为 `401`，不存在或对该用户不可见的账本资源为 `404`，交易版本或幂等请求冲突为 `409`，依赖暂时不可用为 `503`。上传超过限制为 `413`，不支持的媒体类型为 `415`。发生错误时记录请求 ID，HTTP 响应仅返回客户端可处理的信息。内部接口的身份传递和访问限制在接入阶段与公开接口同时验收。

## 本地开发和验证

以下命令在相应阶段创建工程文件后执行。Java 服务开发时本机运行，基础设施由 Compose 管理。数据库凭据、JWT 签名密钥和对象存储访问凭据通过开发环境注入。示例配置只放占位值。Windows PowerShell 下源文件和 Maven 编码用 UTF-8。

```powershell
java -version
mvn -version
docker info --format '{{.ServerVersion}}'
docker compose -f deploy/docker-compose.yml config --quiet
docker compose -f deploy/docker-compose.yml up -d mysql
mvn -B -ntp verify
```

- P0 联调用真实 MySQL，检查 `/actuator/health`、Flyway 历史表和创建账本接口的落库结果。自动化验证使用随机端口和独立测试数据库，覆盖合法、未认证、无效参数请求。Maven `verify` 运行单元和集成测试。
- 接口变更要通过真实 HTTP 验收。涉及 H5 变更时用手机视口的无头浏览器检查核心交互、异常 HTTP 请求与前端控制台错误。用户越权、重复交易和版本冲突进入常规回归。
- 异步链路使用真实 RabbitMQ 和 MySQL 覆盖队列中断、不可路由、重复投递、版本乱序、删除墓碑、超限导入以及确认后重启。用事件 ID、任务状态和数据库汇总核对结果。
- 启动每个新服务时检查 `mvn -pl lifeledger-services/<模块名> -am dependency:tree`，确认依赖管理生效。变更共享依赖或跨服务契约时执行全量 `mvn -B -ntp verify` 和相关跨服务联调。
- 构建和运行证据随阶段验收记录。设计阶段已核对本地工具版本、Boot 缓存和官方兼容资料，工程构建与运行验证属于 P0。
