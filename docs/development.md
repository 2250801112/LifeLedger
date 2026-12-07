# LifeLedger 开发文档

评审稿 · 2026-11-19

业务规则见 [需求文档](requirements.md)，模块、数据权限和事件机制见 [初始架构](architecture/initial-design.md)。

## 本机及依赖基线

| 组件 | 版本或选型 | 证据与启用时机 |
| --- | --- | --- |
| Java / Maven | Java `11`、Maven 3.9.x，编译目标 `release=11` | 本机 `java`、`javac` 均为 `11.0.31`，`mvn` 为 `3.9.16` 且使用同一 Java 版本 |
| Spring Boot | `2.7.18`，根 POM 用 `spring-boot-starter-parent` | 骨架阶段验证依赖解析、编译与启动。[Spring Boot 2.7.18 系统要求](https://docs.spring.io/spring-boot/docs/2.7.18/reference/html/getting-started.html#getting-started.system-requirements) |
| 开发工具 | Lombok `1.18.30`、springdoc-openapi `1.8.0` | Lombok 沿用 Boot 管理版本，只用于编译。Swagger UI 在 `api-docs` profile 下启用，1.8.0 是兼容 Boot 2.x 的最后一个开源版本。[Lombok Maven 配置](https://projectlombok.org/setup/maven) [springdoc 兼容性](https://springdoc.org/v1/) |
| 持久化 | MySQL `8.4.13`、MyBatis-Plus `3.5.18`、Flyway `8.5.13`、MySQL Connector/J `8.0.33` | Compose 和集成测试使用同一 MySQL 镜像版本。Flyway 与驱动沿用 Boot 管理版本。Flyway 对 MySQL 8.4 提示超出其验证范围，项目以真实迁移和落库用例验证当前链路。[MyBatis-Plus 安装说明](https://baomidou.com/getting-started/install/) |
| Spring Cloud | `2021.0.9` BOM、Gateway Starter | Gateway 按公开接口显式配置路由。分析服务用 Spring MVC 的 `RestTemplate` 转发用户 Bearer Token 校验账本权限。[Spring Cloud 2021.0.9 发布说明](https://spring.io/blog/2023/12/20/spring-cloud-2021-0-9-aka-jubilee-is-now-available/) |
| 注册和配置 | Spring Cloud Alibaba `2021.0.6.2`、Nacos 客户端 `2.2.0`、服务端 `2.5.5` | 使用 Java 11、Boot `2.7.18` 和 Cloud `2021.0.9` 验证配置加载、服务注册和 Gateway 负载均衡路由。[Spring Cloud Alibaba 2021.x 版本说明](https://sca.aliyun.com/en/docs/2021/overview/version-explain/) [Nacos 2.5.5 发布](https://github.com/alibaba/nacos/releases/tag/2.5.5) |
| 异步与缓存 | Spring AMQP + RabbitMQ、MinIO、Redis | V1.0 账单导入先接 RabbitMQ 和 MinIO，Redis 随限流或已定义的缓存场景接入。各阶段在 Compose 中锁定验收版本 |
| 测试与观测 | Actuator、Micrometer、JUnit 5、Testcontainers `1.21.4` | Maven `verify` 通过 Failsafe 启动随机端口的 HTTP 应用和独立 MySQL，使用临时 RSA 签名验证鉴权 |
| 手机 H5 | Vue 3、TypeScript、Vite | 业务页面沿用现有控件与样式，报表采用页面图表和数据表。本机 Node `22.20.0`、npm `10.9.3` |
| 容器 | Docker Compose、MySQL `8.4.13` | 本机 Docker CLI `29.6.2`、Compose `5.3.1`。启动 MySQL 或运行集成测试前用 `docker info` 确认可连接引擎 |

Java 11 是本地开发约束。Spring Boot `2.7.18` 是 2.x 的最后一个开源支持版本，Spring Cloud `2021.0.x` 开源系列也已结束维护。此基线用于本地开发和验证。公网部署前需要评审受支持的运行栈或有效的厂商安全维护方案。[Spring Boot 2.7.18 发布说明](https://spring.io/blog/2023/11/23/spring-boot-2-7-18-available-now/) [Spring Cloud 2021.0.9 发布说明](https://spring.io/blog/2023/12/20/spring-cloud-2021-0-9-aka-jubilee-is-now-available/)

## 交付顺序

| 阶段 | 实施内容 | 完成条件 |
| --- | --- | --- |
| 工程骨架 | Maven 聚合工程、五个服务的启动入口和 Actuator、手机 H5 入口、MySQL Compose | 五个服务可打包，健康检查返回 `UP`。H5 可安装依赖、构建并在浏览器中打开。Compose 配置可解析 |
| P0 账本创建 | `ledger-service` 接入 MySQL、Flyway、认证和错误响应，提供真实账本创建接口 | Java 11 下 `mvn -B -ntp verify` 通过。应用可启动，Flyway 完成迁移，HTTP 创建账本后可查到实际 MySQL 记录，未认证和参数错误用例返回预期状态 |
| MVP 个人记账 | `user-service` 注册、登录和刷新，Gateway 路由和鉴权，账本、账户、分类和手动收支，手机 H5 | 手机尺寸浏览器能登录、记账、查询和编辑流水，重复提交只入库一次，跨用户请求被拒绝 |
| V1.0 交易扩展 | 同账本账户间转账、原支出关联退款 | 转账可编辑和删除，退款累计不能超过原支出 |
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
| MVP | Ledger | `GET /api/v1/ledgers`，`GET/POST /api/v1/ledgers/{ledgerId}/accounts`，`GET/POST /api/v1/ledgers/{ledgerId}/categories`，`GET/POST /api/v1/ledgers/{ledgerId}/records`，`PUT/DELETE /api/v1/records/{recordId}` |
| V1.0 | Ledger | `POST /api/v1/ledgers/{ledgerId}/imports`，`GET /api/v1/imports/{taskId}`，`GET /api/v1/imports/{taskId}/preview`，`POST /api/v1/imports/{taskId}/confirm` 和 `/retry` |
| V1.0 | Analysis | `GET /api/v1/ledgers/{ledgerId}/overview` 和 `/statistics`，`GET/POST /api/v1/ledgers/{ledgerId}/budgets`，`PUT /api/v1/ledgers/{ledgerId}/budgets/{budgetId}` |
| V1.0 | Notification | `GET /api/v1/notifications`，`PATCH /api/v1/notifications/{notificationId}` 标记已读 |

无效请求为 `400`，未认证为 `401`，不存在或对该用户不可见的账本资源为 `404`，交易版本或幂等请求冲突为 `409`，依赖暂时不可用为 `503`。上传超过限制为 `413`，不支持的媒体类型为 `415`。发生错误时记录请求 ID，HTTP 响应仅返回客户端可处理的信息。内部接口的身份传递和访问限制在接入阶段与公开接口同时验收。

### 创建个人账本

`POST /api/v1/ledgers` 接收 `Authorization: Bearer <access-token>` 和 `Content-Type: application/json`。请求体为 `{"name":"日常账本"}`，名称去掉首尾空白后须为非空文本且长度上限为 100。额外字段、格式错误和非法名称返回 `400 INVALID_REQUEST`。

账本服务使用配置的 RSA 公钥验证 `RS256` 签名，验证 `iss`、`aud=lifeledger-api` 和 `exp`。`sub` 是正的 64 位十进制用户 ID，用作账本所有者。令牌缺失或无效返回 `401 UNAUTHENTICATED`。媒体类型不匹配返回 `415 UNSUPPORTED_MEDIA_TYPE`，数据库连接失败返回 `503 DEPENDENCY_UNAVAILABLE`。错误响应中的 `requestId` 对应 `X-Request-Id` 响应头。

成功返回 `201` 和 `{"id":"1","name":"日常账本","currency":"CNY","timeZone":"Asia/Shanghai"}`。`id` 由 MySQL 生成，以十进制字符串传给客户端，避免 JavaScript 对 64 位整数的精度损失。Flyway 在启动时执行 `V1__create_ledger_book.sql`。

`GET /api/v1/ledgers` 使用同一个 Bearer JWT，只返回当前用户创建的账本，按账本 ID 倒序。每项沿用创建接口的响应字段。

### 账本账户

| 接口 | 请求和响应 |
| --- | --- |
| `POST /api/v1/ledgers/{ledgerId}/accounts` | JSON `{"name":"微信"}`，成功 `201`，返回 `{"id":"1","ledgerId":"2","name":"微信"}` |
| `GET /api/v1/ledgers/{ledgerId}/accounts` | 成功 `200`，按账户 ID 倒序返回数组。空账本返回 `[]` |

两个接口均要求 Bearer JWT。`ledgerId` 是正的 64 位十进制整数，以不带前导零的形式传入。账户名称去掉首尾 Unicode 空白后须为非空文本，长度上限为 100 个 Unicode 码点。非法路径参数、无效 JSON 和额外字段返回 `400 INVALID_REQUEST`，账本不存在或不属于当前用户返回同一个 `404 NOT_FOUND`。

账户是账本内的记账选项。首版只记录名称，同名账户各自有独立 ID。Flyway 的 `V2__create_ledger_account.sql` 新建 `ledger_account`，外键指向 `ledger_book`。`id` 和 `ledgerId` 在响应中使用字符串。

### 账本分类

| 接口 | 请求和响应 |
| --- | --- |
| `POST /api/v1/ledgers/{ledgerId}/categories` | JSON `{"name":"餐饮","type":"EXPENSE"}`，成功 `201`，返回 `{"id":"1","ledgerId":"2","name":"餐饮","type":"EXPENSE"}` |
| `GET /api/v1/ledgers/{ledgerId}/categories` | 成功 `200`，按分类 ID 倒序返回收入和支出分类。新账本的列表为空 |

两个接口均要求 Bearer JWT，由账本所有者操作。`ledgerId` 与账户接口的约定一致。名称去掉首尾 Unicode 空白后须为非空文本，长度上限为 100 个 Unicode 码点。`type` 必须是 `INCOME` 或 `EXPENSE`。路径参数、请求体或类型无效返回 `400 INVALID_REQUEST`，账本不存在或不属于当前用户返回 `404 NOT_FOUND`。

同名分类各自有独立 ID，响应中的 `id` 和 `ledgerId` 使用字符串。Flyway 的 `V3__create_ledger_category.sql` 新建 `ledger_category`，以外键关联账本，并约束数据库中的分类类型。

### 手动流水

| 接口 | 请求和响应 |
| --- | --- |
| `POST /api/v1/ledgers/{ledgerId}/records` | 请求头 `Idempotency-Key` 和 JSON 流水字段。创建及等价重放均返回 `201` 和首次响应 |
| `GET /api/v1/ledgers/{ledgerId}/records` | 返回 `200` 和流水数组，按发生时间、记录 ID 依次倒序。无结果时返回 `[]` |
| `PUT /api/v1/records/{recordId}` | 发送完整流水字段和当前 `version`，成功返回 `200`、更新后的流水和递增后的版本 |
| `DELETE /api/v1/records/{recordId}?version=1` | 查询参数携带当前版本，成功返回 `204`。流水从列表中移除 |

所有接口要求 Bearer JWT。账本或流水不存在、属于其他用户时返回 `404 NOT_FOUND`。创建和修改的流水字段如下。

```json
{
  "accountId": "1",
  "categoryId": "2",
  "type": "EXPENSE",
  "amount": "28.50",
  "occurredAt": "2026-11-25T12:00:00+08:00",
  "note": "午餐"
}
```

`accountId` 和 `categoryId` 是正整数的十进制字符串，均须属于这条流水的账本，分类类型须与 `INCOME` 或 `EXPENSE` 一致。金额用正的十进制字符串，最多 16 位整数、2 位小数。发生时间使用带偏移的 ISO 8601 时间，精度最多微秒，按 UTC 落库和返回。备注可省略或传 `null`，保存为空字符串，最多 200 个 Unicode 码点。响应带字符串 `id`、`ledgerId`，金额固定两位小数，新流水的 `version` 为数字 `1`。

列表可选 `accountId`、`categoryId`、`type`、`from` 和 `to`，多个条件同时生效。时间范围含 `from`、不含 `to`。查询参数中的时区正号须编码为 `%2B`，也可直接用 UTC 时间。

新增键允许 1 至 128 个 ASCII 字母、数字或 `._:-`，按用户和账本隔离。同一键比对规范化字段，等价的金额、时间及空备注视为相同请求。首次响应与流水同事务写入，流水变更后重放仍返回首次响应。相同键用于不同数据返回 `409 IDEMPOTENCY_CONFLICT`，旧版本修改或删除返回 `409 VERSION_CONFLICT`，无效参数或引用返回 `400 INVALID_REQUEST`。

Flyway V4 新建 `ledger_record` 和 `ledger_record_creation`。流水和幂等记录保存在账本数据库。

### 账户间转账

沿用流水的新增、查询、修改和删除接口。新增仍携带 `Idempotency-Key`，修改或删除仍携带当前版本。

```json
{
  "accountId": "1",
  "toAccountId": "2",
  "type": "TRANSFER",
  "amount": "100.00",
  "occurredAt": "2026-11-25T12:00:00+08:00",
  "note": "现金存入银行卡"
}
```

`accountId` 为转出账户，`toAccountId` 为转入账户。两者必须属于同一账本且不同。转账省略 `categoryId`，收支省略 `toAccountId`。列表支持 `type=TRANSFER`，按账户筛选时匹配转出或转入账户，按分类筛选时仅返回有对应分类的流水。按需求，转账对消费预算的影响为零。

Flyway V5 在流水表上增加转入账户及外键，约束收支和转账的字段组合。已有收支及首次响应记录可继续查询和重放。H5 在有两个账户时可进入转账表单，转账列表显示资金方向。

### 原支出关联退款

沿用流水的新增、查询、修改和删除接口。H5 在支出编辑窗口提供「登记退款」，流水类型支持筛选「退款」。

```json
{
  "type": "REFUND",
  "originalRecordId": "3",
  "amount": "40.00",
  "occurredAt": "2026-12-01T12:00:00+08:00",
  "note": "退回部分款项"
}
```

`originalRecordId` 指向同一账本内的支出。退款请求省略账户和分类，响应继承原支出的 `accountId` 和 `categoryId`。修改退款时携带当前 `version`，并继续引用同一笔原支出。退款保留实际退款时间，未来消费统计按原支出的月份和分类冲减。

新增、修改和删除退款在事务内锁定原支出。部分退款可登记多次，累计金额超过原支出返回 `409 REFUND_LIMIT_EXCEEDED`。原支出仍有关联退款时，删除或修改金额、类型、发生时间、账户及分类返回 `409 EXPENSE_HAS_REFUNDS`，备注仍可修改。删除退款后释放相应可退金额。新增退款同样支持 `Idempotency-Key` 重放。

Flyway V6 为流水表增加原支出外键，并更新收支、转账和退款的字段约束。

### 用户注册、登录与刷新

| 接口 | 请求与响应 |
| --- | --- |
| `POST /api/v1/auth/register` | JSON `{ "username": "ledger_user", "password": "…" }`，成功 `201`，返回字符串 `id` 和 `username`。用户名重复返回 `409 USERNAME_TAKEN` |
| `POST /api/v1/auth/login` | 同样的 JSON，成功 `200`，返回 `accessToken`、`expiresIn` 并设置刷新 Cookie。凭证错误返回 `401 UNAUTHENTICATED` |
| `POST /api/v1/auth/refresh` | 请求携带 `lifeledger_refresh` Cookie 和 `Content-Type: application/json`，可发送 `{}`。成功 `200`，返回新的访问令牌并替换 Cookie。令牌缺失、过期或已用过返回 `401` |

用户名统一转小写，可用 3 至 32 个英文字母、数字或下划线。密码至少 10 个字符且最多 72 个 UTF-8 字节，`user_db` 仅存 BCrypt 哈希。访问令牌由用户服务使用 RSA 私钥签发，有效期 15 分钟，受众为 `lifeledger-api`。刷新令牌保存在 `HttpOnly`、`SameSite=Strict` 的 Cookie 中，有效期 30 天，数据库只存 SHA-256 哈希。刷新时在同一个事务内锁定并撤销旧令牌，再写入新令牌。

### Gateway 统一入口

| 从 Gateway `8080` 请求 | 上游 | 网关鉴权 |
| --- | --- | --- |
| `POST /api/v1/auth/register`、`/login`、`/refresh` | `user-service` | 用户服务处理登录凭证或刷新 Cookie |
| `GET/POST /api/v1/ledgers`、`GET/POST /api/v1/ledgers/{ledgerId}/accounts`、`GET/POST /api/v1/ledgers/{ledgerId}/categories`、`GET/POST /api/v1/ledgers/{ledgerId}/records`、`PUT/DELETE /api/v1/records/{recordId}` | `ledger-service` | 校验 Bearer JWT 的 `RS256` 签名、签发者、受众、有效期及用户 ID |

网关按方法和完整路径匹配已注册的路由，保留原始查询参数、Bearer 令牌、Cookie 和业务响应。账本服务继续独立认证并检查资源归属。未注册的方法或路径返回 `404 NOT_FOUND`，Swagger 与内部端点通过所属服务访问。网关自己的健康检查是 `GET /actuator/health`。

网关生成 `X-Request-Id` 并覆盖客户端的同名值。用户和账本服务沿用网关发出的 UUID 作为日志和响应的请求 ID，单独直连服务时可以自行生成。连接被拒绝、建立连接超时、等待上游响应超时或收到响应头前连接断开返回 `503 DEPENDENCY_UNAVAILABLE`。连接超时为 2 秒，等待响应头超时为 10 秒。网关关闭自动重试，避免在上游已写入但响应丢失时重复发送业务请求。

### CSV 上传和异步预览

启动导入所需的本地服务时，在 `deploy/.env` 填写 RabbitMQ 和 MinIO 的独立凭证。

```powershell
docker compose --env-file deploy/.env -f deploy/docker-compose.yml --profile imports up -d --wait mysql rabbitmq minio
```

将同一组 `LIFELEDGER_RABBITMQ_USERNAME`、`LIFELEDGER_RABBITMQ_PASSWORD`、`LIFELEDGER_MINIO_ACCESS_KEY`、`LIFELEDGER_MINIO_SECRET_KEY` 传给账本服务，再以 `--spring.profiles.active=imports` 启动。默认连接本机 RabbitMQ `5672` 和 MinIO `9000`，可用 `LIFELEDGER_RABBITMQ_HOST`、`LIFELEDGER_RABBITMQ_PORT` 和 `LIFELEDGER_MINIO_ENDPOINT` 修改。默认私有桶名为 `lifeledger-imports`，可由 `LIFELEDGER_MINIO_BUCKET` 配置，已有桶须关闭匿名访问。Compose 从固定版本的官方源码构建本地 MinIO 镜像。

| 接口 | 请求和响应 |
| --- | --- |
| `POST /api/v1/ledgers/{ledgerId}/imports` | `multipart/form-data` 的 `file` 部分上传 UTF-8 CSV，最多 10 MiB。成功返回 `202`、任务 ID 和 `CREATED` |
| `GET /api/v1/imports/{taskId}` | 读取 `CREATED`、`PARSING`、`PREVIEW_READY` 或 `FAILED`，失败时返回错误码 |
| `GET /api/v1/imports/{taskId}/preview` | 解析完成后读取逐行结果，解析未完成或解析失败时返回 `409 PREVIEW_NOT_READY` |

三个接口经 Gateway 鉴权，并在账本服务复核资源归属。CSV 第一行为字段名，必填列为 `occurredAt,type,amount`。其余可用字段名为 `accountId,categoryId,toAccountId,originalRecordId,note`，按对应交易类型填写。空白可选字段省略。CSV 支持带引号的逗号、双引号和跨行备注，预览的 `lineNumber` 指记录开始的实际文件行。文件超过 10,000 条数据行、UTF-8 无效、表头无效或引号未闭合等导致 CSV 无法解析时标记整任务失败。

预览的 `READY` 表示当前通过手工流水校验，`INVALID` 表示字段或引用不合规，`POSSIBLE_DUPLICATE` 表示文件内相似行或账本已有相似流水，按时间、金额、类型和业务引用匹配。预览只写暂存行，确认入账时会重新校验。当前通用 CSV 预览没有可信来源交易号。

Flyway V7 创建任务、预览行和解析 Outbox 三张表。上传先保存私有对象，任务和 Outbox 同事务写入，事务回滚时清理该对象。发布器用 15 秒租约领取待发送记录，收到 RabbitMQ 确认且没有退回后移除 Outbox。消费者按任务行锁提交预览结果，重复消息可安全回放。解析依赖调用失败最多执行三次，耗尽后进入死信队列。死信消费者将待处理任务标记为失败，数据库暂不可用时保留这条消息。

### CSV 确认入账和失败行重试

| 接口 | 行为 |
| --- | --- |
| `POST /api/v1/imports/{taskId}/confirm` | 确认要写入的行，返回 `202` 和任务状态。同一组选中行再次确认返回当前状态，已确认后变更选择返回 `409 IMPORT_ALREADY_CONFIRMED` |
| `POST /api/v1/imports/{taskId}/retry` | 重试指定的失败行，返回 `202` 和任务状态。已入账行在重试请求中直接保留，未选中的行不会被重新导入。执行期间返回 `409 IMPORT_IN_PROGRESS` |
| `GET /api/v1/imports/{taskId}` | 查看 `IMPORTING`、`SUCCEEDED`、`PARTIAL_FAILED` 或 `FAILED`，以及 `importedCount`、`skippedCount`、`failedCount` |
| `GET /api/v1/imports/{taskId}/preview` | 确认后也可查询逐行结果。状态为 `PENDING`、`IMPORTED`、`FAILED` 或 `SKIPPED`，入账成功行附 `recordId` |

确认和重试的请求体都使用 `{"rows":[{"lineNumber":2},{"lineNumber":3,"fields":{"occurredAt":"2026-12-03T12:00:00+08:00","type":"EXPENSE","amount":"29.90","accountId":"1","categoryId":"2"}}]}`。行号须属于当前任务且不可重复。省略 `fields` 时使用暂存字段，传入时完整替换该行字段，只接受 CSV 模板中的字段名，字段值使用 UTF-8 字符串或 `null`，业务值按手工新增流水约定在批处理中校验。确认时未选中的行统一标记为跳过，疑似重复行只在用户选中时执行。通用 CSV 仍以疑似重复为主，跨任务重复上传需要用户根据预览判断。

启用 `imports` profile 后，账本服务每批最多处理 50 行。确认事务把选中行标为待处理，并把任务变为 `IMPORTING`，由 MySQL 中的任务状态驱动后台执行。批处理复用手工流水的账户、分类和退款约束，同事务提交流水、行结果和任务计数。服务重启后继续处理待执行行。Flyway V8 增加行结果和任务计数字段。

### 手机 H5 账单导入

在「我的」中打开「账单导入」，可以下载 CSV 表头模板、查账户和分类 ID，以及上传文件。解析完成后从底部打开预览，默认选中可导入行，疑似重复行由用户手动勾选。无效行可先修正，再加入确认列表。确认按钮显示选中的笔数。确认后可查看入账、跳过和失败的数量及逐行原因，失败行可修改后重试。返回「流水」时会重新读取当前账本。

同一浏览器标签页会按账本记住最近一次上传成功的任务，页面刷新后可重新打开「账单导入」查看进度和结果。尚未提交的勾选与修正保存在当前页面。导入服务按上节方式启用 `imports` profile。

## 交易变更 Outbox

Flyway V9 创建 `ledger_record_outbox`。手工新增和 CSV 导入共用流水写入入口。新增、编辑和删除流水时，账本服务在同一个 MySQL 事务中写入变更快照。导入批次还在这个事务中提交逐行结果和任务计数。Outbox 写入失败时回滚当前事务。重复新增请求使用原响应，过期版本、跳过和业务校验失败的导入行均不写事件。

事件类型为 `ledger.transaction.changed`，`eventVersion` 当前为 `1`。`eventId` 是 UUID，`aggregateId` 是交易 ID，`aggregateVersion` 是数值版本，`eventTime` 是生成事件时的 UTC 时间。同一笔交易的同一版本只能写入一次。正常快照沿用流水版本，删除事件保留删除前的快照，设置 `deleted: true` 并使用下一版本。

事件的 `snapshot` 包含 `recordId`、`ledgerId`、`type`、`amount`、`currency`、`accountId`、`toAccountId`、`categoryId`、`occurredAt`、`statMonth` 和 `deleted`。业务 ID 与金额使用字符串，转入账户和分类不适用时值为 `null`。`occurredAt` 保留 UTC，`statMonth` 按账本时区计算。退款快照额外带 `originalRecordId`、`originalCategoryId` 和 `originalStatMonth`，用于冲减原支出的分类和月份。

启用账本服务的 `statistics` profile 后，Flyway V10 增加投递状态、重试时间和回填游标。发布器领取到期事件，发送持久消息至 `ledger.transaction.changed`。收到 RabbitMQ 确认且消息未被退回时设置 `published_at`。失败保留 `last_failure` 和下一次处理时间，延迟最长 60 秒。已发布行保留为回填去重依据。消费队列由分析服务声明。

V10 迁移记录历史流水 ID 上界。回填每批最多扫描 100 条，补齐没有历史事件的现存流水，快照和游标在同一事务内提交。V11 为 Outbox 行分配投递序号。账本内的写入串行取得序号，发布器确认本账本的在途事件后再发下一条。停滞的消息只阻塞它所属账本的后续事件。对同一个 CSV 提交批次，按文件行顺序入账，先分配退款事件的投递序号，再分配其他流水的事件序号，避免批次净额没有过线却被中间值触发。升级前停止旧账本进程，迁移后分析侧按版本统一处理历史和实时事件。

## 消费分析、预算和通知

交易队列使用单活跃消费者。事件抵达分析服务后，事务先锁定所属账本的投影行，再校验事件 ID 和交易版本。更新会撤销旧贡献并应用新贡献，删除会撤销旧贡献并保留删除版本。月度表分别累计收入与净支出，分类表累计净支出。转账对两个汇总都没有影响，退款按原支出月份和分类记负数。消费共尝试 3 次，仍失败转到 `ledger.transaction.changed.dead`。排查后重放时保留事件 ID 和 `x-lifeledger-record-order` 消息头。

概览、报表和预算读取均先转发用户 JWT 到账本服务的 `GET /internal/v1/ledgers/{ledgerId}/access`。账本所有者得到 `204`，不可见的账本得到 `404`。分析服务无法完成权限校验时返回 `503 DEPENDENCY_UNAVAILABLE`。网关只公开业务路由。

| 接口 | 行为 |
| --- | --- |
| `GET /api/v1/ledgers/{id}/overview?month=2026-12` | 返回 `month`、`currency`、`income`、`netExpense`、`updatedAt` 和 `budgets` |
| `GET /api/v1/ledgers/{id}/statistics?month=2026-12` | 返回账本汇总、按分类的净支出和截至选定月份的 12 个月趋势。空月份补零，`updatedAt` 表示该账本最后一次投影更新时间 |
| `GET /api/v1/ledgers/{id}/budgets?month=2026-12` | 查询总预算和各支出分类预算。每项包括 `id`、`month`、`categoryId`、`limit`、`spent` |
| `POST /api/v1/ledgers/{id}/budgets` | 以 `{"month":"2026-12","categoryId":null,"limit":"1000.00"}` 创建预算，成功返回 `201`，同账本、月份和范围重复创建为 `409 BUDGET_EXISTS` |
| `PUT /api/v1/ledgers/{id}/budgets/{budgetId}` | 沿用创建请求体修改上限，月份和分类须与原预算一致 |
| `GET /api/v1/notifications` | 查询当前用户的站内提醒，按 ID 倒序返回最多 50 条，传入 `beforeId` 查询更早的提醒 |
| `PATCH /api/v1/notifications/{notificationId}` | 标记为已读，返回 `204`。重复调用保留首次已读时间，其他用户无法读取或修改 |

读取接口省略月份时使用北京时间的当前月份。业务 ID 和金额用字符串，时间是 UTC。预算范围用 `null` 表示整个账本，分类范围只接受该账本的支出分类。投影更新和预算改额使用同一个分析侧账本锁。保存预算时分析服务检查账本的最新投递序号，历史回填或事务变更尚未投影时返回 `503 PROJECTION_INITIALIZING`，H5 提示等待流水同步后再提交。已使用金额达到 80% 或 100% 时，按预算和阈值唯一记录触发并同事务写入通知 Outbox。通知服务消费 `analysis.budget.threshold.reached` 并使用触发 ID 去重，死信队列为 `analysis.budget.threshold.reached.dead`。

手机 H5 底栏为「首页」「流水」「记一笔」「报表」「我的」。首页按选中月份展示净支出、收入、月度预算和最近三笔交易。中央加号打开记账弹层，流水页支持按月、分类、账户和时间筛选，也可搜索备注、分类或账户。在「我的」可切换账本、导入账单、管理预算和账户分类、查看通知或隐藏金额。

报表保留分析服务返回的分类排行和月度趋势。周柱图使用已加载的流水，按账本时区分为 1–7 日、8–14 日、15–21 日及 22 日至月末，退款冲减原支出的所在周。保存交易后，流水先显示成功结果，首页和报表重新读取统计，异步投影未更新时仍可手动刷新。页面切换、弹层、金额输入和图表动效遵循系统的减少动态效果设置。

## 本地开发和验证

在仓库根目录运行以下命令。服务默认监听本机回环地址，端口为 Gateway `8080`、Ledger `8081`、User `8082`、Analysis `8083`、Notification `8084`。每个服务提供 `/actuator/health`。

```powershell
java -version
mvn -version
mvn -B -ntp verify
```

H5 在 `lifeledger-web` 目录运行 `npm ci` 后，通过 `npm run dev` 启动开发服务器。用 `npm run build` 构建静态文件，`npm run preview` 在本机预览。

页面使用同源 `/api`。Vite 的开发和预览服务默认将它转发到 `http://127.0.0.1:8080`，可用 `LIFELEDGER_GATEWAY_URL` 指定网关地址。本机 HTTP 使用回环地址，并以 `local` profile 启动用户服务。通过网络访问时使用 HTTPS。部署静态文件时，在同一站点把 `/api` 转发给 Gateway。

注册或登录后，可在「账户与分类」创建账本、账户和收支分类，再从「流水」新增或编辑记录。访问令牌保存在页面内存，刷新页面时由 HttpOnly Cookie 恢复会话。保存新流水失败后，在同一个编辑窗口内重试相同内容会沿用原提交键。编辑或删除遇到版本冲突时，返回流水列表即重新读取数据。

联调数据库时，将 `deploy/.env.example` 复制为 `deploy/.env`，填写 MySQL 管理员及四个服务的本地密码。MySQL 在 `127.0.0.1:3307` 提供 `ledger_db`、`user_db`、`analysis_db` 和 `notification_db`，对应 `lifeledger_ledger`、`lifeledger_user`、`lifeledger_analysis` 和 `lifeledger_notification`。`deploy/.env` 由 Git 忽略。MySQL 容器在首次初始化数据卷时使用这些值。

```powershell
docker info --format '{{.ServerVersion}}'
docker compose --env-file deploy/.env -f deploy/docker-compose.yml config --quiet
docker compose --env-file deploy/.env -f deploy/docker-compose.yml up -d --wait mysql
```

手动运行账本服务时，设置 `SPRING_DATASOURCE_URL` 为 `jdbc:mysql://127.0.0.1:3307/ledger_db`，通过 `SPRING_DATASOURCE_USERNAME` 和 `SPRING_DATASOURCE_PASSWORD` 提供连接账号。用 `LIFELEDGER_JWT_ISSUER` 设置可信签发者，`LIFELEDGER_JWT_PUBLIC_KEY_LOCATION` 指向 PEM 公钥资源，例如 `file:./jwt-public.pem`。随后启动 `java -jar lifeledger-services/ledger-service/target/ledger-service-0.1.0-SNAPSHOT.jar`，在另一个终端检查 `Invoke-RestMethod http://127.0.0.1:8081/actuator/health`。

沿用已有 MySQL 数据卷时，在更新 `deploy/.env` 并启动 MySQL 后，执行以下命令补建缺少的库和账号。

```powershell
docker compose --env-file deploy/.env -f deploy/docker-compose.yml exec -T mysql sh /docker-entrypoint-initdb.d/20-create-user-db.sh
docker compose --env-file deploy/.env -f deploy/docker-compose.yml exec -T mysql sh /docker-entrypoint-initdb.d/30-create-statistics-dbs.sh
```

用手工签发 JWT 创建过账本的 P0 练习卷应与新用户入口隔离。接入现有数据前，逐一核对 `ledger_book.owner_id` 与 `user_account.id` 的归属。普通本地联调使用新数据卷，保留原练习卷供回看。

运行用户服务时，在单独终端将 `SPRING_DATASOURCE_URL` 改为 `jdbc:mysql://127.0.0.1:3307/user_db`，设置 `lifeledger_user` 及其密码。同一组 `LIFELEDGER_JWT_ISSUER`、`LIFELEDGER_JWT_PUBLIC_KEY_LOCATION` 用于两个服务，用户服务额外设置 `LIFELEDGER_JWT_PRIVATE_KEY_LOCATION`，指向对应的 PKCS#8 PEM 私钥。启动命令为 `java -jar lifeledger-services/user-service/target/user-service-0.1.0-SNAPSHOT.jar`。本机 HTTP 联调时可给用户服务加 `--spring.profiles.active=local`，HTTPS 使用默认的 Secure Cookie。

运行网关时配置与账本服务相同的 `LIFELEDGER_JWT_ISSUER` 和 `LIFELEDGER_JWT_PUBLIC_KEY_LOCATION`，执行 `java -jar lifeledger-services/gateway-service/target/gateway-service-0.1.0-SNAPSHOT.jar`。上游地址默认是用户服务 `http://127.0.0.1:8082` 和账本服务 `http://127.0.0.1:8081`，可用 `LIFELEDGER_USER_URI`、`LIFELEDGER_LEDGER_URI` 分别覆盖。浏览器可从网关原样接收用户服务返回的刷新 Cookie。

完整 V1.0 联调时，使用 `--profile imports up -d --wait mysql rabbitmq minio` 启动 Compose 依赖，并把 RabbitMQ 用户和密码传给账本、分析与通知服务。账本服务使用 `--spring.profiles.active=imports,statistics`，分析与通知分别使用自身数据库和与账本服务相同的 JWT 公钥及签发者。分析内部权限请求使用 `LIFELEDGER_LEDGER_URI`，默认回环端口 `8081`。在各自的终端运行对应 JAR。

```powershell
java -jar lifeledger-services/analysis-service/target/analysis-service-0.1.0-SNAPSHOT.jar
java -jar lifeledger-services/notification-service/target/notification-service-0.1.0-SNAPSHOT.jar
```

分析和通知默认监听 `8083`、`8084`。使用自定义端口时，可在网关设置 `LIFELEDGER_ANALYSIS_URI` 和 `LIFELEDGER_NOTIFICATION_URI`。只需统计和通知时，可使用 Compose 的 `statistics` profile 启动 RabbitMQ。

### Nacos 注册与配置

使用 `mvn -Pgovernance -B -ntp package` 构建加载 Nacos 的服务。准备一段至少 32 字节的随机内容并做 Base64 编码，设置为 `LIFELEDGER_NACOS_AUTH_TOKEN`。另行设置随机的 `LIFELEDGER_NACOS_IDENTITY_KEY` 和 `LIFELEDGER_NACOS_IDENTITY_VALUE`，然后运行下列命令。

```powershell
docker compose -f deploy/governance/compose.yml config --quiet
docker compose -f deploy/governance/compose.yml up -d
```

在本机打开 Nacos 控制台 `http://127.0.0.1:8848/nacos/`，首次启动先初始化管理员密码。创建 ID 为 `lifeledger` 的命名空间，在其中以 `LIFELEDGER` 为 Group 发布 `deploy/governance/lifeledger-governance.yml`，Data ID 为 `lifeledger-governance.yml`。创建应用账号和角色，为角色配置以下权限。

| 资源 | 权限 |
| --- | --- |
| `lifeledger:LIFELEDGER:naming/*` | `rw` |
| `lifeledger:LIFELEDGER:config/lifeledger-governance[.]yml` | `r` |

客户端使用 `LIFELEDGER_NACOS_USERNAME` 和 `LIFELEDGER_NACOS_PASSWORD` 提供应用账号。在原启动参数上追加 `governance` profile 和配置目录参数，保留服务各自的 JWT、数据库和消息配置。例如账本服务可使用下列命令。

```powershell
java -jar lifeledger-services/ledger-service/target/ledger-service-0.1.0-SNAPSHOT.jar --spring.profiles.active=imports,statistics,governance --spring.config.additional-location=file:./deploy/governance/
```

用户服务本机联调使用 `local,governance`，网关、分析和通知使用 `governance`。网关从 Nacos 读取 `lb://` 上游地址，公开路由仍由网关代码定义。分析服务的内部账本权限调用使用 `LIFELEDGER_LEDGER_URI`。若改本机 Nacos HTTP 端口，设置 `LIFELEDGER_NACOS_SERVER_ADDR` 并把 gRPC 端口设为 HTTP 端口加 1000。

启动服务时加 `--spring.profiles.active=api-docs` 可查看 Swagger UI。需要同时打开本机 HTTP Cookie 和接口文档时，用户服务使用 `--spring.profiles.active=local,api-docs`。账本和用户文档分别在 `http://127.0.0.1:8081/swagger-ui.html`、`http://127.0.0.1:8082/swagger-ui.html`，原始规范为各服务的 `/v3/api-docs`。登录取得 `accessToken` 后，在账本 Swagger UI 的 **Authorize** 中填入令牌。默认配置关闭接口文档。

- P0 联调用真实 MySQL，检查 `/actuator/health`、Flyway 历史表和创建账本接口的落库结果。自动化验证使用随机端口和独立测试数据库，覆盖合法、未认证、无效参数请求。Maven `verify` 运行单元和集成测试。
- 接口变更要通过真实 HTTP 验收。涉及 H5 变更时用手机视口的无头浏览器检查核心交互、异常 HTTP 请求与前端控制台错误。用户越权、重复交易和版本冲突进入常规回归。
- 异步链路使用真实 RabbitMQ 和 MySQL 覆盖队列中断、不可路由、重复投递、版本乱序、删除墓碑、超限导入以及确认后重启。用事件 ID、任务状态和数据库汇总核对结果。
- 启动每个新服务时检查 `mvn -pl lifeledger-services/<模块名> -am dependency:tree`，确认依赖管理生效。变更共享依赖或跨服务契约时执行全量 `mvn -B -ntp verify` 和相关跨服务联调。
- 每次完成一个业务模块，汇报入口、数据流、关键实现、验证结果和未覆盖范围，再进入下一模块。
