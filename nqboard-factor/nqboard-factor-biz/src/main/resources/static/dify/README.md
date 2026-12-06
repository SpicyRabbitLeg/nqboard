# 因子盘前与盘中复核 Workflow

主动查行情、公告及联网分析可使用独立的 [A 股研究 Agent](factor-research-agent.md)。

在 Dify Studio 导入 `factor-review.yml`，为复核的 LLM 节点选择已配置的模型。发布应用后，在 **访问 API** 中生成该应用的 API Key。DSL 默认模型为 `gpt-4o-mini`，温度为 `0.1`。发布修改时更新服务端的工作流及提示词版本，运行归档会保留入队时的模型和版本。

| 服务端环境变量 | 含义 |
| --- | --- |
| `FACTOR_AGENT_ENABLED` | 启用剧本和信号复核，默认关闭 |
| `FACTOR_DIFY_BASE_URL` | factor 服务可访问的 Dify Service API 地址，包含 `/v1` |
| `FACTOR_DIFY_API_KEY` | 该应用的 API Key，由部署环境注入 |
| `FACTOR_DIFY_WORKFLOW_ID` | 配置后核对 Dify 响应中的工作流 ID |
| `FACTOR_DIFY_WORKFLOW_VERSION` / `FACTOR_DIFY_PROMPT_VERSION` | 已发布定义及提示词版本，均默认 `factor-review-v1` |
| `FACTOR_DIFY_MODEL_ID` / `FACTOR_DIFY_TEMPERATURE` | 与 Dify 部署一致的模型及温度 |
| `FACTOR_DIFY_TIMEOUT_SECONDS` / `FACTOR_DIFY_REVIEW_TTL_SECONDS` | 单次请求超时与盘中复核总有效期，默认 15 秒和 60 秒 |
| `FACTOR_DIFY_MAX_ATTEMPTS` | 包含首次请求在内的尝试上限，默认 2 次 |

依次执行 `db/nqboard_factor.sql` 和 `db/nqboard_factor_upms.sql`，在 `nqboard` 主库初始化因子表、菜单和权限。工作流的读取节点只处理 NQBoard 随请求提供的冻结证据。公告原文的来源链接属于研究证据，工作流不打开链接。NQBoard 校验返回的身份、版本和引用范围。盘中确认还需通过本地闭合行情复查，随后由盘中提醒页通过事件游标接收持久化变更。

同一股票的规则状态和 Dify 复核状态独立保留，可通过规则事件定位出入参及工作流运行 ID。
