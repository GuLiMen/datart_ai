# Datart AI 智能分析助手增强版

本项目基于开源的 Datart 数据可视化平台进行深度二次开发，内嵌了强大的 **AI ChatBI（智能数据分析助手）**，支持通过自然语言对话（Text-to-SQL）直接查询业务数据、生成 ECharts 可视化图表，并提供深度数据洞察。

## 🌟 核心增强特性

1. **自然语言查数 (Text-to-SQL)**
   - 自动识别当前所选数据源与数据库，精准提取 Schema（表结构、列类型）。
   - 强制约束方言（MySQL / ClickHouse / Doris），彻底解决跨库查询语法兼容问题。
   - 自动补全数据库前缀，避免 `No database selected` 等常见报错。

2. **上下文多轮对话记忆**
   - 所有的对话都会按“用户+组织”维度自动落库保存（`ai_chat_conversation` / `ai_chat_message`）。
   - 自动维持最近 50 条上下文记忆。在多轮对话中，AI 能够听懂“在这个基础上再加个按天分组”的追问，不再“失忆”。

3. **智能图表渲染 (Chart Suggestion)**
   - AI 在输出 SQL 的同时，会自动判断最适合展示该数据维度的图表类型（柱状图、折线图、饼图）。
   - 前端无缝集成 ECharts，除了展示数据表格，还会根据 AI 的建议**直接画出精美的统计图表**。

4. **高级特性：SQL 自动纠错与深度洞察**
   - **SQL Retry (自我纠错)**：当 AI 偶发写错字段名或语法时，后端会捕获 JDBC 异常，并自动将报错信息回传给 AI 进行最多 3 次的自我修复。对用户而言，几乎“永远不会报错”。
   - **Data Insights (数据洞察)**：系统会把真实查询出的结果数据（JSON）二次发送给大模型，让 AI 扮演资深数据分析师，给出针对查询结果的专业业务洞察（1~3 句话总结）。

5. **字段中文名展示（可选）**
   - 后端会让大模型返回 `columnLabels`（字段名/别名 → 中文名）映射，前端表格表头优先显示中文字段名，不影响实际 SQL/图表字段匹配。

6. **更强的 SQL 安全限制**
   - 更严格的只读校验（禁止多语句、危险关键字等）并增强 LIMIT 处理，避免无意的全表扫描或超大返回结果。

---

## 🚀 编译与部署

### 1. 环境准备
- JDK 8 / 11
- Maven 3.6+
- Node.js 16+（必须大于 14，否则会报错）
- npm 8+

### 2. 前端构建
由于前端集成了巨大的依赖库，建议**单独预先构建前端**（并分配足够的内存）：

```bash
cd frontend
# 临时调大 Node 内存到 6GB，防止 Terser 压缩时 OOM (Call retries were exceeded)
export NODE_OPTIONS="--max_old_space_size=6144"

# 安装依赖（建议使用国内淘宝新源 registry.npmmirror.com）
npm install --legacy-peer-deps

# 完整构建前端（含主应用和后台 task）
npm run build:all
```

### 3. 后端打包组装
前端构建成功后，回到项目根目录，通过 Maven 打包生成最终的免安装版 ZIP：

```bash
cd ..
# 跳过测试，且跳过 Maven 的前端构建步骤（直接用刚刚打好的 build 目录）
# 注意：不要在“前端 build 完成之后”再执行 mvn clean，否则会导致 frontend/build 被清理，从而打包失败
mvn install -DskipTests -Dexec.skip=true
```

打包成功后，在 `server/target/` 下会生成 `datart-server-1.0.0-rc.3-install.zip`。

### 4. 完整重新编译（包含 clean）的推荐顺序
如果你确实需要从零开始 clean（例如清理旧的后端 target），建议按以下顺序执行，避免把前端产物删掉导致后端打包失败：

```bash
# 1) 先 clean（这一步可能会清理 frontend/build）
mvn clean -DskipTests

# 2) 再重新构建前端
cd frontend
export NODE_OPTIONS="--max_old_space_size=6144"
npm install --legacy-peer-deps
npm run build:all
cd ..

# 3) 最后打包后端 install.zip（跳过 exec，复用前端 build）
mvn install -DskipTests -Dexec.skip=true
```

---

## ⚙️ 配置文件说明

解压 install.zip 后，编辑 `config/datart.conf`。除了常规的数据库配置外，你必须在末尾追加 AI 相关的配置。

本项目兼容所有 **OpenAI-compatible** 的大模型网关（如 DeepSeek、阿里云百炼 Qwen 等）。

### 示例：对接阿里云百炼（Qwen）

```properties
# 开启 AI 助手
datart.ai.enabled=true

# OpenAI 兼容网关地址（不要带引号和反引号）
datart.ai.base-url=https://dashscope.aliyuncs.com/compatible-mode

# 聊天接口路径
datart.ai.endpoint-path=/v1/chat/completions

# 模型名称（以控制台实际 Model ID 为准）
datart.ai.model=qwen-plus

# API Key
datart.ai.api-key=<YOUR_API_KEY>

# 其他高级调优（可选）
datart.ai.timeout-ms=60000
datart.ai.query.default-limit=1000
datart.ai.query.max-limit=1000
datart.ai.query.require-limit=true
datart.ai.chat.max-messages-per-conversation=50
```

### 示例：对接 DeepSeek

```properties
datart.ai.enabled=true
datart.ai.base-url=https://api.deepseek.com
datart.ai.endpoint-path=/chat/completions
datart.ai.model=deepseek-v4-flash
datart.ai.api-key=<YOUR_API_KEY>
```

### 示例：对接智谱 AI (GLM)

智谱 AI 同样提供了完全兼容 OpenAI 规范的 API 接口，可直接配置使用：

```properties
datart.ai.enabled=true
datart.ai.base-url=https://open.bigmodel.cn/api/paas/v4
datart.ai.endpoint-path=/chat/completions
# 这里填写 glm-4 或 GLM5.1 等你在控制台拿到的实际模型名称
datart.ai.model=glm-5.1
datart.ai.api-key=你的智谱API_KEY
```

## 🧭 使用入口

- 系统登录后，页面底部居中会显示“AI”悬浮按钮，点击进入独立页面：
  - `/#/organizations/<orgId>/ai-assistant`
