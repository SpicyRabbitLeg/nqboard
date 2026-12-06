# A 股独立研究 Agent

`factor-research-agent.yml` 是 Dify 0.7.0 DSL 的独立 Agent 应用，可在 Dify 单独对话使用。NQBoard 的盘前与盘中自动复核使用各自的固定证据，历史回放读取当时归档数据。

## 上线步骤

1. 在 factor 服务设置 `FACTOR_RESEARCH_TOOLS_ENABLED=true`，通过服务端环境变量设置长度至少 32 个字符的 `FACTOR_RESEARCH_TOOL_KEY`。供应商查询读取因子服务原有的 `TUSHARE_TOKEN`。日线和分钟权限以该 Tushare 账号实际授权为准。
2. 在 Dify 的工具设置安装 Tavily 插件，为 Tavily Search 配置工作区的 Tavily API Key。
3. 把 `factor-research-tools.openapi.json` 的 `servers[0].url` 改成 Dify 容器实际可访问的 factor 地址，然后在 Dify 导入为自定义工具。微服务网关使用 `/factor`，单体入口使用 `/admin`，直接访问 factor 服务时使用服务自己的实际应用前缀。使用 API Key 鉴权，HTTP 请求头配置为 `X-Factor-Research-Key`，值使用第 1 步设置的独立密钥。
4. 导入 `factor-research-agent.yml`，选择已授权模型。为 Tavily Search 选择工作区凭据，将第 3 步生成的四个查询工具加到该 Agent。自定义工具的标识由 Dify 工作区生成，跨环境导入后在 Agent 编辑器重新绑定。
5. 在 Agent 调试页先问「查询浦发银行最近一个有日线的交易日，并找公司公告或交易所来源解释变化」。运行记录应包含日线数据和网页搜索工具调用。再问「查上证综指某日 09:45 的一分钟数据」。缺指数权限时应返回明确的来源状态，或显示实际存在的本地归档，回答应披露缺口。

日线和公告默认查最近七个自然日，日期范围上限 31 天。分钟每次查一个证券和一个交易日，最多返回最近 120 根闭合分钟。结果有查询时刻、来源、可见时间和记录 ID。指数和股票必须用正确资产类型。网页证据应带原始链接，转载时间不能推定为最初披露时间。
