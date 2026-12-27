# 餐饮集团统一门户 + 单点登录（sky-portal）

第一档：**统一门户 + SSO**，不做微前端。订货（8080）/ ERP（8081）/ 财务（8082）/
中央厨房 MES（8084，前端 5176）/ 人事考勤 HR（8085）/ 物流配送 TMS（8086，前端 5178）保持独立部署，
经 Keycloak 实现一次登录、单点通行、统一退出；门户（8083）做入口卡片与跨系统待办汇总。

## 选型

| 部件 | 选型 | 理由 |
|---|---|---|
| 身份中心 | Keycloak **26.0.7**（26.0 线稳定补丁，固定 tag）+ PostgreSQL 16 | 开源 OIDC 标准实现，realm 导入即用；固定小版本防自动升级 |
| 门户 BFF | Spring Boot **2.7.3**（与三系统同代 2.7.x）+ **Java 17** | Java 17 与 ERP 一致；门户为新建无历史包袱，财务保持 Java 11 不受影响 |
| 门户前端 | **Vue 3 + Vite + TypeScript** | 与订货系统同栈，零学习成本；页面轻量故不引 Element Plus |
| 代理 | nginx 样例 `nginx/sky-group.conf` | 九路子路径统一入口（含 /mes、/hr、/tms、/wms） |

BFF 模式：浏览器只拿 HttpOnly 会话 Cookie，access/id token 只存服务端 Session，前端 JS 永不接触令牌。

## 架构图（文字版）

```
                         ┌──────────── Keycloak 26.0.7 (:8180, /auth) ────────────┐
                         │  realm: sky-group                                        │
                         │  clients: portal / ordering / erp / mes / hr / tms / finance (public+PKCE，portal 带各系统 audience mapper)│
                         │  roles: 19 个 realm roles（含 MES 生产岗 3 个、HR 2 个、TMS 2 个、WMS 仓储管理员 1 个，作业员复用 operator），用户属性 storeCode 等 │
                         └───────▲───────────────▲──────────────▲─────────────▲─────┘
                    OIDC 授权码+PKCE│               │              │             │
   浏览器 ──► 门户前端 (5175 dev / nginx /portal/)   │              │             │
        │         │ /api (Cookie)                   │              │             │
        │         ▼                                 │              │             │
        │    门户 BFF (:8083) ──登录跳转/回调────────┘              │             │
        │         │  带 access token 并行调用待办 API                │             │
        │         ├── GET /api/portal/todos ──► 订货 (:8080) ───────┘             │
        │         ├── GET /api/portal/todos ──► ERP  (:8081) ────────────────────┘
        │         ├── GET /api/portal/todos ──► MES  (:8084) ────────────────────┘
        │         ├── GET /api/portal/todos ──► HR   (:8085) ────────────────────┘
        │         ├── GET /api/portal/todos ──► TMS  (:8086) ────────────────────┘
        │         └── GET /api/portal/todos ──► 财务 (:8082) ──(各自 OIDC 登录)──┘
        └── 点击入口卡片 ──► 各系统（已有 SSO 会话则免密进入）
   nginx（可选统一入口）：/portal→8083  /ordering→8080  /erp→8081  /mes→8084  /hr→8085  /tms→8086  /finance→8082  /auth→8180
```

## 目录

```
sky-portal/
├── keycloak/
│   ├── docker-compose.yml      # Keycloak + PostgreSQL，首次启动导入 realm
│   └── sky-group-realm.json    # realm: 8 clients / 19 roles / 19 演示用户（含 MES、HR、TMS 与 WMS）
├── backend/                    # 门户 BFF（Spring Boot 2.7.3, Java 17, :8083）
│   └── src/main/java/com/sky/portal/
│       ├── oidc/               # PKCE/state/nonce、登录回调、id_token 验签、统一退出
│       └── portal/             # 入口卡片可见性、待办聚合降级、/api/me|cards|todos
├── frontend/                   # Vue3+Vite+TS（登录页 / 首页）
├── nginx/sky-group.conf        # 反向代理样例
└── .env.example                # 环境变量样例（直连与 nginx 两种口径）
```

## 启动顺序

**Keycloak → 各系统 → 门户**（门户待办聚合依赖各系统，Keycloak 是全部登录的前提）。

```bash
# 1) Keycloak（管理台 http://localhost:8180/auth/admin ，初始 admin / admin-dev-password，生产必改）
cd keycloak && docker compose up -d
#    首次启动自动导入 sky-group-realm.json；改 JSON 后需删卷重导或管理台手动导入

# 2) 各系统（各自目录按其 README 启动，端口 8080/8081/8084(MES)/8085(HR)/8086(TMS)/8082，并开启其 OIDC 配置）

# 3) 门户 BFF
cd ../backend && mvn spring-boot:run        # :8083，配置全环境变量，见 ../.env.example

# 4) 门户前端（开发）
cd ../frontend && npm install && npm run dev   # http://localhost:5175 ，/api 代理到 8083（订货 5173/ERP 5174/门户 5175 不冲突）
```

无 Keycloak 联调（本地演示模式）：BFF 以 `PORTAL_OIDC_ENABLED=false PORTAL_DEMO_ENABLED=true` 启动，
登录页出现角色选择，可验证卡片显隐与待办降级；**生产严禁开启 demo**。

## 两种访问方式

| | 本地直连 | nginx 代理 |
|---|---|---|
| 门户 | http://localhost:5175（前端）+ 8083（BFF） | https://<域名>/portal/ |
| 订货 / ERP / MES / HR / TMS / 财务 | 前端 5173（/admin/ /user/ /rider/）+后端 8080 / 前端 5174+后端 8081 / 前端 5176+后端 8084 / 8085 / 前端 5178+后端 8086 / 8082 | /ordering/ /erp/ /mes/ /hr/ /tms/ /finance/ |
| Keycloak | http://localhost:8180/auth | https://<域名>/auth |
| BFF 环境变量 | `.env.example` 默认值 | 按 `.env.example` 注释改 issuer/redirect/入口/Cookie Secure |
| 前端构建 | `npm run build` | `VITE_BASE=/portal/ npm run build`，产物由 nginx 静态托管或 BFF 同源托管 |
| Keycloak redirect URI | realm 已预置 localhost 直连与 `http://localhost/<系统>/*` | 生产域名须在管理台追加 `https://<域名>/...`，勿通配任意域名 |

注意：nginx 子路径下各系统须各自配置 context-path / 前端 base（`nginx/sky-group.conf` 头部注释写明配合项）。

## 演示账号（生产必须删除或改密）

统一占位密码 **`Demo@12345`**，每角色 1 个。属性与三系统种子对齐（整合收尾核对版）：
演示门店 `SH001`/区域 `EAST`/成本中心 `CC-SH001`（订货 p14 种子 + 财务种子，
ERP 种子门店编码已同步统一为 SH001），中央仓 `WH-CENTRAL`（ERP 种子）。
`storeCode/regionCode/costCenter/warehouseCode` 四属性在 7 个 client 上均有
protocol mapper 进 id/access token；portal client 另有 audience mapper
（aud 含 ordering/erp/mes/hr/tms/finance），门户 BFF 用 portal token 调各系统待办靠它放行
（订货校验 aud 含 ordering 或 azp=ordering，财务 aud/azp 白名单，ERP 可选 aud，
MES 校验 aud 含 mes 或 azp=mes，HR 校验 aud 含 hr 或 azp=hr，TMS 校验 aud 含 tms 或 azp=tms）。

| 账号 | 角色 | storeCode | regionCode | warehouseCode | costCenter | 可见卡片（=实际准入） |
|---|---|---|---|---|---|---|
| admin | group-admin | — | HQ | — | CC-HQ | 订货+ERP+MES+HR+TMS+WMS+财务 |
| hq.purchasing | hq-purchasing | — | HQ | — | CC-PUR | 订货+ERP |
| area.manager | area-manager | SH001 | EAST | — | CC-SH001 | 订货+ERP |
| store.manager | store-manager | SH001 | EAST | — | CC-SH001 | 订货+ERP+HR+财务 |
| procurement | procurement-specialist | SH001 | EAST | — | CC-SH001 | 订货+ERP |
| warehouse | warehouse | — | EAST | WH-CENTRAL | CC-WH01 | ERP |
| logistics | logistics | — | EAST | WH-CENTRAL | CC-LOG | 订货+ERP |
| production.manager | production-manager | — | EAST | WH-CENTRAL | CC-MES | MES |
| operator | operator | — | EAST | WH-CENTRAL | CC-MES | MES+WMS |
| quality | quality | — | EAST | WH-CENTRAL | CC-MES | MES |
| accountant | finance-accountant | — | HQ | — | CC-FIN | 订货（只读）+ERP（只读）+财务 |
| reviewer | finance-reviewer | — | HQ | — | CC-FIN | 订货（只读）+ERP（只读）+财务 |
| cashier | cashier | SH001 | EAST | — | CC-SH001 | 订货（只读）+财务 |
| hr.admin | hr-admin | — | HQ | — | CC-HR | HR |
| employee | employee | SH001 | EAST | — | CC-SH001 | HR |
| dispatcher | dispatcher | — | EAST | WH-CENTRAL | CC-LOG | TMS |
| driver | driver | — | EAST | WH-CENTRAL | CC-LOG | TMS |
| warehouse.admin | warehouse-admin | — | EAST | WH-CENTRAL | CC-WH01 | WMS |
| executive | executive-readonly | — | HQ | — | CC-EXEC | 订货+ERP+MES+HR+TMS+WMS+财务（只读） |

卡片可见性规则（BFF `SystemCatalog` 为权威，前端只渲染；与三系统实际准入对齐，
可见即可入、不可见即被该系统明确拒绝）：
订货=除 warehouse 外全部（logistics=物流配送，finance-*/cashier/executive 落财务只读）；
ERP=除 cashier 外全部（store-manager/procurement/area-manager 为本店只读 MERCHANT，
须 storeCode；finance-*/executive 为财务只读）；
MES=production-manager/operator/quality/group-admin/executive-readonly
（生产现场系统，其余角色无卡片）；
HR=hr-admin/employee/store-manager（复用，本店排班审批）/group-admin/
executive-readonly（人事数据敏感，其余角色无卡片）；
TMS=dispatcher（调度）/driver（司机）/group-admin/executive-readonly
（配送现场系统，其余角色无卡片；既有 logistics 是订货物流配送/ERP 拣货，
不自动获得 TMS 卡片，TMS 准入只认 dispatcher/driver）；
WMS=warehouse-admin（仓储管理员）/operator（作业员，复用既有现场作业
角色，与 WMS 本地 OPERATOR 同名直映）/group-admin/executive-readonly
（仓内作业系统，其余角色无卡片；既有 warehouse 是 ERP 仓库账角色，
不自动扩权进 WMS，仓储管理权限须另行授予 warehouse-admin）；
财务=group-admin/finance-accountant/finance-reviewer/cashier/executive-readonly/store-manager。
无匹配角色无卡片，不默认放行。
前提：订货要求同名本地员工档案 + 集团角色交集（不自动建档），ERP 允许虚拟用户
（范围须可解析），财务 JIT 建号——卡片不绕过各系统本地校验，建档步骤见下文启动验证。

## 角色映射表（最终版，Keycloak realm role → 三系统本地角色）

以三系统实现为准汇总（订货 `docs/SSO统一登录与门户待办.md`、ERP/财务 README
SSO 节）；「—」=该系统明确拒绝（门户无卡片）：

| Keycloak role | 订货（ordering） | ERP（erp） | 财务（finance） | 人事考勤（hr） |
|---|---|---|---|---|
| group-admin | HQ_ADMIN 总部管理员 | ADMIN | FINANCE_ADMIN 财务管理员 | HR_ADMIN 人事管理员（全集团） |
| hq-purchasing | HQ_PURCHASER 总部采购 | PURCHASER 采购（全部，不能审批） | — | — |
| area-manager | REGION_MANAGER 区域经理（本区域） | MERCHANT 本店只读（须 storeCode；仅 regionCode 拒绝，ERP 无区域范围） | — | — |
| store-manager | STORE_MANAGER 店长（本店） | MERCHANT 本店只读（storeCode） | STORE_READONLY 本店只读（须 storeCode） | STORE_MANAGER 店长（本店排班/请假审批，store-manager 复用，须 storeCode） |
| procurement-specialist | STORE_PURCHASER 门店采购专员（本店） | MERCHANT 本店只读（storeCode） | — | — |
| warehouse | —（提示去 ERP） | WAREHOUSE 仓库（限本仓：本地绑定或 warehouseCode） | — | — |
| logistics | LOGISTICS 物流配送 | PICKER 拣货（限本仓，只拣货/发货+库存只读） | — | — |
| finance-accountant | FINANCE_READONLY 财务只读 | FINANCE 财务只读（全部只读） | ACCOUNTANT 会计制单 | — |
| finance-reviewer | FINANCE_READONLY 财务只读 | FINANCE 财务只读（全部只读） | REVIEWER 审核 + PAYMENT_APPROVER 付款审批 | — |
| cashier | FINANCE_READONLY 财务只读 | — | CASHIER 出纳（只支付已审批付款+对账） | — |
| executive-readonly | FINANCE_READONLY 财务只读 | FINANCE 财务只读（全部只读） | MANAGEMENT_READONLY 管理层只读 | MANAGEMENT_READONLY 管理层只读 |
| hr-admin | — | — | — | HR_ADMIN 人事管理员（全集团人事考勤排班、月结） |
| employee | — | — | — | EMPLOYEE 普通员工（本人考勤/排班/请假） |
| dispatcher | — | — | — | —（TMS 本地角色 DISPATCHER 调度：排线派车/异常处置） |
| driver | — | — | — | —（TMS 本地角色 DRIVER 司机：本人配送任务/签收） |

数据范围：订货查本地档案 store_id/region_id 并与令牌属性核对（不一致拒绝）；
ERP 门店类靠 storeCode 查门店映射、仓库类靠本地绑定/warehouseCode（冲突拒绝，
解析不到拒绝、绝不空范围放行）；财务只按 storeCode 限本店；HR 的
hr-admin 全集团、store-manager 按 storeCode 限本店、employee 只看本人
（本地员工档案与令牌用户名/storeCode 核对，不一致拒绝）。
多角色：订货取本地档案∩令牌映射交集，ERP 取优先级最高者（本地同名用户角色须一致），
财务取权限并集。

## 接口约定

门户 BFF：`GET /api/auth/login`（302 Keycloak）、`GET /api/auth/callback`、`POST /api/auth/logout`
（返回 `{logoutUrl}` 前端跳转完成单点登出）、`GET /api/me`、`GET /api/portal/cards`、
`GET /api/portal/todos`、`GET /api/portal/event-health`（事件核对预留位，见下）。

SSO 静默刷新：登录回调把 access/refresh token 与到期时刻存服务端 Session；
`/api/me`、`/api/portal/todos` 在 access token 到期前 30 秒（`PORTAL_OIDC_REFRESH_SKEW_SECONDS`）
先用标准 refresh_token grant 静默刷新，待办聚合中单系统返回 401 时强制刷新一次并只重试
被拒系统。刷新被明确拒绝（invalid_grant 等）→ 接口返回明确 re-login 信号
（401 + `authState=token_expired`，或聚合中途 200 顶层 `reLoginRequired=true`），
前端横幅提示重新登录、不静默失效；Keycloak 暂时不可达则保留旧令牌降级
（`authState=refresh_unavailable`），不误报过期。未登录为 401 + `authState=unauthenticated`，
与令牌过期、系统不可用三者前端可辨。

待办聚合：BFF 带 `Authorization: Bearer <access_token>` 并行调各可见系统
（含 MES `MES_BASE_URL` 默认 http://localhost:8084、HR `HR_BASE_URL`
默认 http://localhost:8085、TMS `TMS_BASE_URL` 默认 http://localhost:8086）
`GET /api/portal/todos`，下游约定响应：

```json
{"system": "ordering", "total": 3,
 "items": [{"title": "待审批订货单", "count": 3, "link": "/orders?status=pending"}]}
```

各系统均顶层返回该形状、不套 Result 信封（MES 待办 `system` 固定为 `mes`、
HR 待办 `system` 固定为 `hr`、TMS 待办 `system` 固定为 `tms`；
整合收尾已统一；BFF 另兼容旧 Result
包装 `{code,msg,data:{...}}` 兜底解析）。BFF 聚合响应每系统一项 `{system, displayName, status, reason?, total, items}`，三态可辨：
`ok` 正常；`unauthorized` + `reason=token_expired`（下游 401，刷新重试后仍拒）/
`forbidden`（下游 403 无权限）；`unavailable` + `reason=timeout|unavailable|http_<码>`
（系统不可用）。单系统超时（连接 1s / 读取 2s，环境变量可调）或不可达只降级该项，
其余系统保留，不整页报错；只聚合当前用户可见系统。顶层另带
`authState` / `reLoginRequired`（见上 SSO 静默刷新）。

跨系统事件契约与核对报表口径见 [docs/事件契约总表.md](docs/事件契约总表.md)
（八系统事件矩阵、统一信封、幂等/重试/死信/对账/告警、按日生产/消费计数对比的
event-stats 接口口径）；门户首页已预留「跨系统事件核对」展示位，
`GET /api/portal/event-health` 未接入数据源前返回 `status=not_connected` 空 rows。

## MES 接入增量（中央厨房，存量最小扩展）

- **入口与待办**：`SystemCatalog` 新增 `mes`（中央厨房 MES，后端 base
  `MES_BASE_URL` 默认 http://localhost:8084、入口 `MES_ENTRY_URL` 默认
  http://localhost:5176/，经 nginx 改 `/mes/`）；可见角色
  production-manager/operator/quality/group-admin/executive-readonly。
  待办聚合自动含 mes：BFF 并行调 `GET {MES_BASE_URL}/api/portal/todos`
  （顶层 `{system:"mes",total,items:[{title,count,link}]}` 契约同其它系统），
  MES 未起/超时只降级该卡为 unavailable。
- **Keycloak realm 增量**（`keycloak/sky-group-realm.json`）：新增 realm roles
  `production-manager`（生产经理）/`operator`（操作工）/`quality`（质检）；
  新增 client `mes`（public + PKCE S256，redirect 预置
  `http://localhost:5176/`、`http://localhost:5176/*`、
  `http://localhost:8084/*`、`http://localhost/mes/*`，web origins
  5176 与 localhost，post-logout 同口径，属性 mapper 四件套 +
  audience mapper `aud=mes`）；portal client 另加 audience-mes mapper
  （BFF 用 portal token 调 MES 待办）；演示用户 production.manager /
  operator / quality 各一（占位密码 Demo@12345，warehouseCode=WH-CENTRAL、
  costCenter=CC-MES）。nginx 样例加 `/mes/` → 8084 代理。
- **存量 realm 必须删卷重导（重要）**：Keycloak `--import-realm` 只在 realm
  不存在时导入，改 JSON 后重启不会自动生效。存量环境二选一：
  1) 删卷重导（本地演示推荐，会清 Keycloak 全部数据、演示账号重置）：
     `cd keycloak && docker compose down -v && docker compose up -d`，
     待健康后核对 5 clients / 14 roles / 14 演示用户；
  2) 不删卷手动补（保留现有账号/密码时）：在管理台按上条逐项新建 3 个
     realm role、client mes（public+PKCE、redirect/origins/post-logout、
     属性与 audience mapper）、给 portal client 加 audience-mes mapper、
     建 3 个演示用户并赋角色与属性。生产环境走手动补并改演示密码/删演示用户。
- **财务损耗契约声明**：MES `QUALITY_FAILED` 报废（disposition=SCRAP）
  由 ERP 生成报损单并发 `INVENTORY_DAMAGED`（inventory-events，另加
  sourceSystem=MES/workOrderNo/batchNo/disposition 字段），财务按既有
  损耗凭证口径消费、不改财务代码；返工（REWORK）只冻结 ERP 库存、
  不发财务事件。详见 ERP README/设计说明第 16 节。

## HR 接入增量（人事考勤排班，存量最小扩展）

- **入口与待办**：`SystemCatalog` 新增 `hr`（人事考勤系统，后端 base
  `HR_BASE_URL` 默认 http://localhost:8085、入口 `HR_ENTRY_URL` 默认
  http://localhost:8085/，经 nginx 改 `/hr/`；前端独立部署时改入口地址）；
  可见角色 hr-admin/employee/store-manager（复用，本店排班审批）/
  group-admin/executive-readonly。待办聚合自动含 hr：BFF 并行调
  `GET {HR_BASE_URL}/api/portal/todos`（顶层
  `{system:"hr",total,items:[{title,count,link}]}` 契约同其它系统，
  如待审批请假/排班异常/月结待确认），HR 未起/超时只降级该卡为
  unavailable。前端角色镜像（`frontend/src/api/portal.ts`）与演示登录
  角色列表同步含 hr-admin/employee。
- **Keycloak realm 增量**（`keycloak/sky-group-realm.json`）：新增 realm
  roles `hr-admin`（人事管理员）/`employee`（普通员工），store-manager
  复用不新建；新增 client `hr`（public + PKCE S256，redirect 预置
  `http://localhost:8085/`、`http://localhost:8085/*`、
  `http://localhost:5177/`、`http://localhost:5177/*`（前端 dev 预留）、
  `http://localhost/hr/*`，web origins 8085/5177 与 localhost，
  post-logout 同口径，属性 mapper 四件套 + audience mapper `aud=hr`）；
  portal client 另加 audience-hr mapper（BFF 用 portal token 调 HR 待办）；
  演示用户 hr.admin（hr-admin，regionCode=HQ、costCenter=CC-HR）/
  employee（employee，storeCode=SH001、regionCode=EAST、
  costCenter=CC-SH001）各一，占位密码 Demo@12345。nginx 样例加
  `/hr/` → 8085 代理。角色映射见上文角色映射表 HR 列。
- **存量 realm 必须删卷重导（重要）**：与 MES 增量同口径，`--import-realm`
  只在 realm 不存在时导入。存量环境二选一：1) 删卷重导（本地演示推荐）：
  `cd keycloak && docker compose down -v && docker compose up -d`，
  待健康后核对 6 clients / 16 roles / 16 演示用户；2) 不删卷手动补：
  在管理台新建 2 个 realm role、client hr（public+PKCE、
  redirect/origins/post-logout、属性与 audience mapper）、给 portal
  client 加 audience-hr mapper、建 2 个演示用户并赋角色与属性。
  生产环境走手动补并改演示密码/删演示用户。
- **财务联动**：HR 月结发 `hr-events` `LABOR_COST_CLOSED`（契约 v1，
  全文 `sky-hr/docs/hr-events-contract.md`），财务生成人件费凭证
  （借 6101 人工费用 / 贷 2211 应付职工薪酬）且门店损益人件费优先
  HR 口径；门户只做入口/待办/SSO，不经手人件费数据。

## TMS 接入增量（物流配送，存量最小扩展）

- **入口与待办**：`SystemCatalog` 新增 `tms`（物流配送 TMS，后端 base
  `TMS_BASE_URL` 默认 http://localhost:8086、入口 `TMS_ENTRY_URL` 默认
  http://localhost:5178/，经 nginx 改 `/tms/`）；可见角色
  dispatcher（调度）/driver（司机）/group-admin/executive-readonly。
  待办聚合自动含 tms：BFF 并行调 `GET {TMS_BASE_URL}/api/portal/todos`
  （顶层 `{system:"tms",total,items:[{title,count,link}]}` 契约同其它系统，
  如待派车/配送异常/待签收），TMS 未起/超时只降级该卡为 unavailable。
  前端角色镜像（`frontend/src/api/portal.ts`）与演示登录角色列表同步含
  dispatcher/driver。既有 `logistics` 角色（订货物流配送/ERP 拣货）不自动
  获得 TMS 卡片——TMS 准入只认 dispatcher/driver，避免旧角色被动扩权。
- **Keycloak realm 增量**（`keycloak/sky-group-realm.json`）：新增 realm
  roles `dispatcher`（调度）/`driver`（司机）；新增 client `tms`
  （public + PKCE S256，redirect 预置 `http://localhost:8086/`、
  `http://localhost:8086/*`、`http://localhost:5178/`、
  `http://localhost:5178/*`、`http://localhost/tms/*`，web origins
  8086/5178 与 localhost，post-logout 同口径，属性 mapper 四件套 +
  audience mapper `aud=tms` + realm-roles mapper（沿用 hr client 结构））；
  portal client 另加 audience-tms mapper（BFF 用 portal token 调 TMS 待办）；
  演示用户 dispatcher/driver 各一（warehouseCode=WH-CENTRAL、
  regionCode=EAST、costCenter=CC-LOG，占位密码 Demo@12345）。nginx 样例加
  `/tms/` → 8086 代理。角色映射：dispatcher→TMS 本地 DISPATCHER（调度）、
  driver→DRIVER（司机）、group-admin→TMS 管理员、executive-readonly→只读；
  其余角色 TMS 明确拒绝（门户无卡片）。
- **存量 realm 必须删卷重导（重要）**：与 MES/HR 增量同口径，`--import-realm`
  只在 realm 不存在时导入。存量环境二选一：1) 删卷重导（本地演示推荐）：
  `cd keycloak && docker compose down -v && docker compose up -d`，
  待健康后核对 7 clients / 18 roles / 18 演示用户；2) 不删卷手动补：
  在管理台新建 2 个 realm role、client tms（public+PKCE、
  redirect/origins/post-logout、属性/audience/realm-roles mapper）、给 portal
  client 加 audience-tms mapper、建 2 个演示用户并赋角色与属性。
  生产环境走手动补并改演示密码/删演示用户。
- **跨系统联动**：TMS 发 `delivery-events`
  （DELIVERY_DEPARTED/ARRIVED/SIGNED/EXCEPTION/DELIVERY_COST_CLOSED）；
  财务消费 DELIVERY_COST_CLOSED 生成配送费凭证（借 6151 配送费用 /
  贷 2242 内部应付-总部，见 sky-finance `docs/事件契约.md` §11），订货消费
  SIGNED/EXCEPTION 生成收货提醒待办（不改收货确认状态机，见 sky-take-out
  `docs/集团内部订货系统设计.md` TMS 节）；门户只做入口/待办/SSO，
  不经手配送数据。

## WMS 接入增量（仓储作业，存量最小扩展）

- **入口与待办**：`SystemCatalog` 新增 `wms`（仓储作业 WMS，后端 base
  `WMS_BASE_URL` 默认 http://localhost:8087、入口 `WMS_ENTRY_URL` 默认
  http://localhost:5179/，经 nginx 改 `/wms/`）；可见角色
  warehouse-admin/operator/group-admin/executive-readonly。
  待办聚合自动含 WMS：BFF 带 portal token 调
  `GET http://localhost:8087/api/portal/todos`（顶层
  `{system:"wms",total,items}`，items 含待上架/波次待拣/盘点差异待审/
  效期预警，link 为 WMS 前端相对路径）；WMS 未起/超时只降级该项为
  unavailable，不拖垮其余系统聚合（与 MES/HR/TMS 同降级口径）。
- **角色口径**：仓储管理员新增 `warehouse-admin`（库位/波次/盘点差异
  审核）；作业员复用既有 `operator`（上架/拣货/盘点执行，与 WMS 本地
  OPERATOR 同名直映，MES 操作工同为现场执行岗）；既有 `warehouse`
  （ERP 仓库账）不自动获得 WMS 卡片（仿 logistics 不自动进 TMS 先例），
  仓储管理权限须另行授予 warehouse-admin。
- **Keycloak**：realm 增 client `wms`（public + PKCE S256，redirect 预置
  8087/5179 与 `http://localhost/wms/*`，属性 mapper 四件套 +
  audience `aud=wms` + realm-roles mapper，沿用 tms client 结构）、
  角色 warehouse-admin（operator 为既有角色复用）、演示用户
  warehouse.admin（warehouseCode=WH-CENTRAL、
  regionCode=EAST、costCenter=CC-WH01，占位密码 Demo@12345）；
  portal client 另加 audience-wms mapper（BFF 用 portal token 调 WMS
  待办，WMS 校验 aud 含 wms 或 azp=wms）。nginx 样例加 `/wms/` → 8087。
  存量 realm 须删卷重导（核对 8 clients / 19 roles / 19 演示用户）
  或管理台手动补同上各项，口径同 TMS 增量。
- **跨系统联动**：WMS 发 `wms-events`
  （PUTAWAY_COMPLETED/PICKING_COMPLETED/STOCKTAKE_DIFF/BATCH_FROZEN），
  ERP 消费记账/冻结（见 sky-supply-erp README WMS 节与 sky-wms
  `docs/设计说明.md` 事件契约）；集货完成通知 TMS 只做契约声明
  （TMS 侧模拟入口，见 sky-wms 设计说明），门户只做入口/待办/SSO。

## 安全口径

- **PKCE S256**：8 个 client 均为 public client + 强制 PKCE，关闭 implicit / direct access grants；
  code_verifier 只存服务端 Session。
- **state / nonce**：登录时随机生成存 Session，回调常量时间比较校验，一次性用后即清，fail-closed。
- **id_token 验签**：JWKS RS256 + iss/aud/exp 精确匹配 + nonce；access token 由三系统各自验签。
- **令牌时效**：access token 5 分钟短时效，门户 BFF 以服务端 refresh token 静默续期
  （见接口约定）；SSO 会话空闲 30 分钟、最长 10 小时；授权码 60 秒。
  realm 已显式开启 `revokeRefreshToken=true` + `refreshTokenMaxReuse=0`（刷新即轮换、
  旧 refresh 立即作废，BFF 在 Session 锁内串行刷新防并行误伤）；
  **不需要 offline_access**：scope 保持 `openid profile email`，标准 refresh 绑定
  SSO 会话、受空闲/最长时限约束，会话结束刷新必然被拒并要求重新登录，
  不发离线长效令牌。存量 realm 须删卷重导或在管理台 Realm settings → Tokens
  手动开启 Revoke Refresh Token 并设 Max Reuse=0 后才生效（口径同各接入增量）。
- **令牌不进 URL/日志**：令牌只走 Authorization 头与服务端 Session；登出刻意不带 id_token_hint
  （用 client_id + post_logout_redirect_uri）；nginx 样例日志格式不记录 query string（回调含 code/state）；
  代码与日志均不打印令牌。
- **单点登出**：门户退出 = 清本地 Session + 跳 Keycloak end-session 注销 SSO 会话，
  三系统下次访问需重新登录。各系统本地会话的即时失效需其自身会话超时/回源校验配合（已知边界）。
- **Cookie**：门户会话 Cookie HttpOnly + SameSite=Lax，生产 https 必须 `PORTAL_COOKIE_SECURE=true`；
  登录成功轮换 Session id 防固定攻击。
- **生产清单**：改 Keycloak 管理员与 DB 密码、删除演示用户、https + KC_HOSTNAME、
  redirect URI 收紧到真实域名（去通配）、demo 开关保持关闭、限制管理台来源 IP。

## 整合后启动验证步骤（最终版）

> ⚠️ 本机无 Docker，Keycloak 与三系统**未做真实联调**；以下为整合对齐后的
> 预期步骤与验收点，首次在有 Docker 的环境按此逐项核对。代码侧已验证项见「验证」。

```bash
# 0) 前置：三系统 Oracle 库已建表+种子（订货 p14 门店 SH001/EAST、ERP 中央仓
#    WH-CENTRAL+门店 SH001、财务门店 SH001）；订货本地员工档案须与演示账号同名建档
#    并分配集团角色/门店区域（如 store.manager→STORE_MANAGER 绑 SH001、
#    area.manager→REGION_MANAGER 绑 EAST、procurement→STORE_PURCHASER 绑 SH001、
#    logistics→LOGISTICS、accountant/reviewer/cashier/executive→FINANCE_READONLY、
#    admin→HQ_ADMIN、hq.purchasing→HQ_PURCHASER；warehouse 在订货无档案亦可）。
#    ERP 可虚拟用户进入（建议预置同名本地用户做审计）；财务自动 JIT 建号。

# 1) Keycloak（首次启动导入 realm；改过 realm JSON 的存量环境须删卷重导或管理台导入）
cd keycloak && docker compose up -d
#    管理台 http://localhost:8180/auth/admin（admin / admin-dev-password）
#    核对：realm sky-group、7 clients 的 redirect/origins 含本地前端
#    （订货 5173 三端、ERP 5174、门户 5175、MES 5176、HR 8085/5177、TMS 8086/5178、财务 8082）、演示用户属性齐全

# 2) 三系统开 OIDC 开关（issuer 统一 http://localhost:8180/auth/realms/sky-group，含 /auth）
#    订货后端 :8080：OIDC_ENABLED=true OIDC_ISSUER_URI=http://localhost:8180/auth/realms/sky-group
#    订货前端 :5173：VITE_OIDC_ISSUER=http://localhost:8180/auth/realms/sky-group npm run dev
#    ERP 后端 :8081：ERP_OIDC_ENABLED=true ERP_OIDC_ISSUER_URI=http://localhost:8180/auth/realms/sky-group
#    ERP 前端 :5174：VITE_OIDC_ISSUER=http://localhost:8180/auth/realms/sky-group npm run dev
#    MES 后端 :8084 / 前端 :5176：OIDC issuer 同上，client_id=mes（public+PKCE，
#                回调 http://localhost:5176/ 已在 realm 预置）
#    HR 后端 :8085：OIDC issuer 同上，client_id=hr（public+PKCE，
#                回调 http://localhost:8085/ 已在 realm 预置，前端 dev 5177 亦预置）
#    TMS 后端 :8086 / 前端 :5178：OIDC issuer 同上，client_id=tms（public+PKCE，
#                回调 http://localhost:5178/ 已在 realm 预置）
#    财务 :8082：OIDC_ENABLED=true OIDC_ISSUER=http://localhost:8180/auth/realms/sky-group
#                （OIDC_CLIENT_SECRET 本地留空：finance 为 public client+PKCE）

# 3) 门户 BFF :8083 + 前端 :5175（见上「启动顺序」），浏览器打开 http://localhost:5175
# 4) 门户登录：点统一登录 → Keycloak 登录页用演示账号（如 store.manager / Demo@12345）
#    → 回跳门户首页，核对 /api/me 角色与属性、卡片与上表「可见卡片」一致、
#      待办各系统均为 ok（顶层格式聚合；单系统未起时该卡 unavailable、其余正常；
#      production.manager/operator/quality 登录只见 MES 卡、待办只调 8084；
#      hr.admin/employee 登录只见 HR 卡、待办只调 8085；
#      dispatcher/driver 登录只见 TMS 卡、待办只调 8086）
# 5) 点入各系统：订货卡→5173/admin/ 应免密进入（SSO 会话）；ERP 卡→5174 免密；
#    财务卡→8082 免密（首次 JIT 建号）。逐角色抽查拒绝口径：warehouse 无订货/财务卡、
#    cashier 无 ERP 卡、hq.purchasing 无财务卡（直访对应系统统一登录应被明确拒绝）
# 6) 统一退出：门户点退出 → 跳 Keycloak end-session → 回门户登录页；
#    再点任一系统入口应重新要求 Keycloak 登录（SSO 会话已注销；
#    各系统本地会话即时失效靠其自身超时，见安全口径已知边界）
```

## 验证

```bash
cd backend && mvn test          # PKCE/state/nonce、卡片显隐、待办降级
cd frontend && npm run typecheck && npm test && npm run build
```

## 遗留 / 边界

- 各系统 OIDC 接入与各自 `/api/portal/todos` 已整合对齐（待办顶层格式、realm
  redirect/origins/属性/mapper、卡片与准入、演示编码 SH001/WH-CENTRAL）；
  本机无 Docker，未与真实 Keycloak+各系统联调，按上文步骤首次验证。
- MES 为存量最小扩展：门户/ERP 侧已接入口/待办/角色与 production-events
  消费，MES 本体（8084/5176）由其自身实现 `/api/portal/todos` 顶层契约后
  待办卡片自动变 ok，未起时只降级该卡。
- HR 为存量最小扩展：门户侧已接入口/待办/角色，财务侧已接 hr-events
  人件费消费，HR 本体（8085）由其自身实现 `/api/portal/todos` 顶层契约
  与月结事件后待办卡片自动变 ok，未起时只降级该卡。
- TMS 为存量最小扩展：门户侧已接入口/待办/角色，财务侧已接 delivery-events
  配送费消费、订货侧已接签收/异常收货提醒，TMS 本体（8086/5178）由其自身
  实现 `/api/portal/todos` 顶层契约与 delivery-events 后待办卡片自动变 ok，
  未起时只降级该卡。
- WMS 为存量最小扩展：门户侧已接入口/待办/角色，ERP 侧已接 wms-events
  消费，WMS 本体（8087/5179）由其自身实现 `/api/portal/todos` 顶层契约
  与 wms-events Outbox 后待办卡片自动变 ok，未起时只降级该卡。
- access token 静默刷新已实现（服务端 refresh + 轮换 + 401 重试 + re-login 信号，
  单测 mock token 端点）；与真实 Keycloak 的刷新联调待有 Docker 环境按启动验证步骤核对
  （含存量 realm 手动开启 Revoke Refresh Token）。
- 事件核对报表：门户展示位与接口口径已预留（docs/事件契约总表.md §5），
  各系统 `event-stats` 未实现前返回 not_connected，不展示假数据。
- 前端生产托管方式（nginx 静态 vs BFF 同源）二选一待部署时定，样例已注明两种。
- Keycloak 生产模式（`start` + 证书 + KC_HOSTNAME）未在本地验证，仅样例注释。

> 五系统联调脚本与报告见 [integration-test/](integration-test/README.md)（2026-12-27 全链实跑归档）。
