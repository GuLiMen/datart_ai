package datart.server.ai.service;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import datart.core.data.provider.Column;
import datart.core.data.provider.Dataframe;
import datart.core.data.provider.ScriptType;
import datart.core.entity.Source;
import datart.core.base.exception.Exceptions;
import datart.server.ai.dto.*;
import datart.server.base.params.TestExecuteParam;
import datart.server.service.DataProviderService;
import datart.server.service.SourceService;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

@Slf4j
@Service
public class AiChatService {

    private final DataProviderService dataProviderService;
    private final SourceService sourceService;
    private final AiChatHistoryService aiChatHistoryService;

    private final OpenAiCompatibleClient openAiClient;
    private final SqlSecurityValidator sqlSecurityValidator;

    @Value("${datart.ai.enabled:false}")
    private boolean enabled;

    @Value("${datart.ai.base-url:}")
    private String baseUrl;

    @Value("${datart.ai.endpoint-path:/v1/chat/completions}")
    private String endpointPath;

    @Value("${datart.ai.api-key:}")
    private String apiKey;

    @Value("${datart.ai.model:}")
    private String model;

    @Value("${datart.ai.timeout-ms:30000}")
    private int timeoutMs;

    @Value("${datart.ai.schema.max-tables:200}")
    private int maxTables;

    @Value("${datart.ai.schema.max-columns-per-table:200}")
    private int maxColumnsPerTable;

    @Value("${datart.ai.schema.max-selected-tables:8}")
    private int maxSelectedTables;

    @Value("${datart.ai.query.default-limit:1000}")
    private int defaultLimit;

    @Value("${datart.ai.query.max-limit:1000}")
    private int maxLimit;

    @Value("${datart.ai.query.require-limit:true}")
    private boolean requireLimit;

    public AiChatService(DataProviderService dataProviderService,
                         SourceService sourceService,
                         AiChatHistoryService aiChatHistoryService) {
        this.dataProviderService = dataProviderService;
        this.sourceService = sourceService;
        this.aiChatHistoryService = aiChatHistoryService;
        this.openAiClient = new OpenAiCompatibleClient();
        this.sqlSecurityValidator = new SqlSecurityValidator();
    }

    public AiChatResponse chat(AiChatRequest request, String userId) throws Exception {
        if (!enabled) {
            Exceptions.msg("AI is disabled");
        }
        if (request == null) {
            Exceptions.msg("Request is empty");
        }
        if (StringUtils.isBlank(request.getOrgId())) {
            Exceptions.msg("orgId is required");
        }
        if (StringUtils.isBlank(request.getSourceId())) {
            Exceptions.msg("sourceId is required");
        }
        if (StringUtils.isBlank(request.getDatabase())) {
            Exceptions.msg("database is required");
        }
        if (StringUtils.isBlank(request.getQuestion())) {
            Exceptions.msg("question is required");
        }
        if (StringUtils.isBlank(userId)) {
            Exceptions.msg("userId is required");
        }

        Source source = sourceService.retrieve(request.getSourceId());
        String dialect = resolveDialect(source);

        AiChatResponse resp = new AiChatResponse();
        resp.setDialect(dialect);

        String conversationId = aiChatHistoryService.ensureConversation(
                request.getOrgId(),
                userId,
                request.getSourceId(),
                request.getDatabase(),
                request.getConversationId(),
                request.getQuestion()
        );
        resp.setConversationId(conversationId);
        
        List<AiChatMessageDTO> history = null;
        if (StringUtils.isNotBlank(request.getConversationId())) {
            try {
                history = aiChatHistoryService.listMessages(request.getOrgId(), userId, conversationId);
            } catch (Exception ignored) {}
        }

        aiChatHistoryService.appendMessage(conversationId, userId, "user", request.getQuestion(), null, null);

        try {
            List<AiTableCandidate> tableCandidates = listTables(request.getSourceId(), request.getDatabase());
            AiTableSelection selection = selectTables(request.getQuestion(), dialect, tableCandidates, history);
            resp.setTableSelection(selection);

            if (Boolean.TRUE.equals(selection.getNeedClarification())) {
                resp.setExplanation(selection.getClarifyingQuestion());
                aiChatHistoryService.appendMessage(conversationId, userId, "assistant", selection.getClarifyingQuestion(), null, null);
                return resp;
            }

            List<String> selectedTables = Optional.ofNullable(selection.getTables())
                    .orElse(Collections.emptyList())
                    .stream()
                    .filter(t -> StringUtils.isNotBlank(t.getName()))
                    .limit(Math.max(maxSelectedTables, 1))
                    .map(AiSelectedTable::getName)
                    .distinct()
                    .collect(Collectors.toList());

            if (selectedTables.isEmpty()) {
                Exceptions.msg("No tables selected");
            }

            Map<String, List<Column>> schema = new LinkedHashMap<>();
            for (String table : selectedTables) {
                Set<Column> columns = dataProviderService.readTableColumns(request.getSourceId(), request.getDatabase(), table);
                List<Column> columnList = columns == null ? Collections.emptyList() : new ArrayList<>(columns);
                if (columnList.size() > maxColumnsPerTable) {
                    columnList = columnList.subList(0, maxColumnsPerTable);
                }
                schema.put(table, columnList);
            }

            int maxRetries = 3;
            String sql = null;
            String explanation = null;
            Object chartSuggestion = null;
            Dataframe dataframe = null;
            Map<String, String> columnLabels = null;

            for (int i = 0; i < maxRetries; i++) {
                try {
                    JSONObject sqlResult = generateSql(request.getQuestion(), dialect, request.getDatabase(), schema, history);
                    sql = sqlResult.getString("sql");
                    explanation = sqlResult.getString("explanation");
                    chartSuggestion = sqlResult.get("chartSuggestion");
                    try {
                        JSONObject labels = sqlResult.getJSONObject("columnLabels");
                        if (labels != null && !labels.isEmpty()) {
                            columnLabels = labels.toJavaObject(Map.class);
                        }
                    } catch (Exception ignored) {
                    }

                    String sqlWithLimit = ensureLimit(sql, dialect);
                    sqlSecurityValidator.validateReadOnly(sqlWithLimit);

                    dataframe = executeSql(request.getSourceId(), sqlWithLimit, resolveLimitSize(sqlWithLimit));
                    sql = sqlWithLimit;
                    break; // Success
                } catch (Exception e) {
                    if (i == maxRetries - 1) {
                        throw e;
                    }
                    // Prepare error message for next retry
                    AiChatMessageDTO errorMsg = new AiChatMessageDTO();
                    errorMsg.setRole("user");
                    errorMsg.setContent("The previous SQL generated an error: " + e.getMessage() + ". Please fix the SQL and return the corrected JSON.");
                    if (history == null) {
                        history = new ArrayList<>();
                    }
                    history.add(errorMsg);
                }
            }

            // Generate Data Insight based on the result
            if (dataframe != null && dataframe.getRows() != null && !dataframe.getRows().isEmpty()) {
                try {
                    String dataInsight = generateDataInsight(request.getQuestion(), dataframe);
                    if (StringUtils.isNotBlank(dataInsight)) {
                        explanation = dataInsight + "\n\n" + (explanation != null ? explanation : "");
                    }
                } catch (Exception ignored) {
                }
            }

            resp.setSql(sql);
            resp.setDataframe(dataframe);
            resp.setExplanation(explanation);
            resp.setChartSuggestion(chartSuggestion);
            resp.setColumnLabels(columnLabels);
            aiChatHistoryService.appendMessage(conversationId, userId, "assistant", explanation, sql, null);
            return resp;
        } catch (Exception e) {
            aiChatHistoryService.appendMessage(conversationId, userId, "assistant", null, null, String.valueOf(e.getMessage()));
            throw e;
        }
    }

    private List<AiTableCandidate> listTables(String sourceId, String database) throws Exception {
        Set<String> tables = dataProviderService.readTables(sourceId, database);
        if (tables == null || tables.isEmpty()) {
            return Collections.emptyList();
        }
        return tables.stream()
                .sorted()
                .limit(Math.max(maxTables, 1))
                .map(t -> new AiTableCandidate(t, ""))
                .collect(Collectors.toList());
    }

    private AiTableSelection selectTables(String question, String dialect, List<AiTableCandidate> tables, List<AiChatMessageDTO> history) {
        StringBuilder tableList = new StringBuilder();
        for (AiTableCandidate t : tables) {
            tableList.append("- ").append(t.getName());
            if (StringUtils.isNotBlank(t.getComment())) {
                tableList.append(" : ").append(t.getComment());
            }
            tableList.append("\n");
        }

        String system = "You are a BI assistant. Return only JSON. Do not return Markdown. " +
                "The JSON schema: {\"tables\":[{\"name\":\"\",\"confidence\":0.0,\"reason\":\"\"}],\"assumptions\":[],\"needClarification\":false,\"clarifyingQuestion\":\"\"}. " +
                "tables[].name must be picked from the candidate table list exactly. confidence is between 0 and 1.";

        String user = "Dialect: " + dialect + "\n" +
                "Question: " + question + "\n" +
                "Candidate tables:\n" +
                tableList;

        List<Map<String, String>> messages = new ArrayList<>();
        Map<String, String> m1 = new HashMap<>();
        m1.put("role", "system");
        m1.put("content", system);
        messages.add(m1);
        
        if (history != null) {
            for (AiChatMessageDTO msg : history) {
                if (StringUtils.isNotBlank(msg.getContent()) || StringUtils.isNotBlank(msg.getSql())) {
                    Map<String, String> hm = new HashMap<>();
                    hm.put("role", "assistant".equals(msg.getRole()) ? "assistant" : "user");
                    String c = StringUtils.defaultString(msg.getContent());
                    if (StringUtils.isNotBlank(msg.getSql())) {
                        c += "\nSQL: " + msg.getSql();
                    }
                    hm.put("content", c.trim());
                    messages.add(hm);
                }
            }
        }

        Map<String, String> m2 = new HashMap<>();
        m2.put("role", "user");
        m2.put("content", user);
        messages.add(m2);

        String content = openAiClient.chatCompletion(baseUrl, endpointPath, apiKey, model, messages, timeoutMs);

        String jsonText = extractJson(content);
        try {
            return JSON.parseObject(jsonText, AiTableSelection.class);
        } catch (Exception e) {
            log.warn("ai table selection parse failed, raw: {}", safe(content));
            Exceptions.msg("AI table selection parse failed");
            return null;
        }
    }

    private JSONObject generateSql(String question, String dialect, String database, Map<String, List<Column>> schema, List<AiChatMessageDTO> history) {
        String system = "You are a Text-to-SQL assistant. Return only JSON. Do not return Markdown. " +
                "The JSON schema: {\"sql\":\"\",\"chartSuggestion\":{\"chartType\":\"TABLE/BAR/LINE/PIE\",\"xAxis\":\"\",\"yAxis\":\"\"},\"explanation\":\"\",\"columnLabels\":{}}. " +
                "columnLabels is a JSON object mapping output column alias/name to a short Chinese display name. " +
                "Generate a single read-only SELECT statement. Do not use multiple statements.\n" +
                "CRITICAL: You MUST prefix every table name with the database name (e.g. `" + database + "`.`table_name`).";

        StringBuilder schemaText = new StringBuilder();
        schemaText.append("Database: ").append(database).append("\n");
        for (Map.Entry<String, List<Column>> entry : schema.entrySet()) {
            schemaText.append("Table ").append(entry.getKey()).append(" columns:\n");
            for (Column c : entry.getValue()) {
                schemaText.append("- ").append(c.columnName()).append(" (").append(c.getType()).append(")\n");
            }
        }

        String dialectHint = dialectHints(dialect);
        String user = dialectHint + "\n" +
                "Question: " + question + "\n" +
                schemaText;

        List<Map<String, String>> messages = new ArrayList<>();
        Map<String, String> m1 = new HashMap<>();
        m1.put("role", "system");
        m1.put("content", system);
        messages.add(m1);
        
        if (history != null) {
            for (AiChatMessageDTO msg : history) {
                if (StringUtils.isNotBlank(msg.getContent()) || StringUtils.isNotBlank(msg.getSql())) {
                    Map<String, String> hm = new HashMap<>();
                    hm.put("role", "assistant".equals(msg.getRole()) ? "assistant" : "user");
                    String c = StringUtils.defaultString(msg.getContent());
                    if (StringUtils.isNotBlank(msg.getSql())) {
                        c += "\nSQL: " + msg.getSql();
                    }
                    hm.put("content", c.trim());
                    messages.add(hm);
                }
            }
        }

        Map<String, String> m2 = new HashMap<>();
        m2.put("role", "user");
        m2.put("content", user);
        messages.add(m2);

        String content = openAiClient.chatCompletion(baseUrl, endpointPath, apiKey, model, messages, timeoutMs);

        String jsonText = extractJson(content);
        try {
            return JSON.parseObject(jsonText);
        } catch (Exception e) {
            log.warn("ai sql parse failed, raw: {}", safe(content));
            Exceptions.msg("AI sql parse failed");
            return null;
        }
    }

    private String generateDataInsight(String question, Dataframe dataframe) {
        String system = "You are a senior data analyst. I will provide you with a user's question and a JSON representation of the query results (first few rows). " +
                "Write a concise, professional business insight (1-3 sentences) directly answering the user's question based on the data. Do NOT use markdown formatting, just plain text.";

        List<List<Object>> rows = dataframe.getRows();
        if (rows.size() > 50) {
            rows = rows.subList(0, 50); // limit to avoid token explosion
        }
        
        List<String> cols = dataframe.getColumns() != null ? dataframe.getColumns().stream()
                .map(c -> c.columnName())
                .collect(Collectors.toList()) : Collections.emptyList();

        Map<String, Object> dataJson = new HashMap<>();
        dataJson.put("columns", cols);
        dataJson.put("rows", rows);

        String user = "Question: " + question + "\nData Result:\n" + JSON.toJSONString(dataJson);

        List<Map<String, String>> messages = new ArrayList<>();
        Map<String, String> m1 = new HashMap<>();
        m1.put("role", "system");
        m1.put("content", system);
        messages.add(m1);
        Map<String, String> m2 = new HashMap<>();
        m2.put("role", "user");
        m2.put("content", user);
        messages.add(m2);

        String content = openAiClient.chatCompletion(baseUrl, endpointPath, apiKey, model, messages, timeoutMs);
        return content != null ? content.trim() : null;
    }

    private Dataframe executeSql(String sourceId, String sql) throws Exception {
        return executeSql(sourceId, sql, Math.max(defaultLimit, 1));
    }

    private Dataframe executeSql(String sourceId, String sql, int size) throws Exception {
        TestExecuteParam param = new TestExecuteParam();
        param.setSourceId(sourceId);
        param.setScript(sql);
        param.setScriptType(ScriptType.SQL);
        param.setSize(Math.max(size, 1));
        return dataProviderService.testExecute(param);
    }

    private String ensureLimit(String sql, String dialect) {
        if (StringUtils.isBlank(sql)) {
            return sql;
        }
        String s = sql.trim();
        if (s.endsWith(";")) {
            s = s.substring(0, s.length() - 1).trim();
        }
        if (!requireLimit) {
            return s;
        }
        if (sqlSecurityValidator.hasTopLevelLimit(s)) {
            if (maxLimit > 0) {
                return "SELECT * FROM (" + s + ") AS __datart_ai_limit LIMIT " + resolveLimitSize(s);
            }
            return s;
        }
        return s + " LIMIT " + resolveLimitSize(s);
    }

    private int resolveLimitSize(String sqlWithOrWithoutLimit) {
        int limit = Math.max(defaultLimit, 1);
        if (maxLimit > 0) {
            limit = Math.min(limit, maxLimit);
        }
        return limit;
    }

    private String resolveDialect(Source source) {
        if (source == null) {
            return "unknown";
        }
        String type = StringUtils.trimToEmpty(source.getType()).toLowerCase(Locale.ROOT);
        if (type.equals("mysql") || type.equals("doris") || type.equals("clickhouse")) {
            return type;
        }
        try {
            Map<String, Object> props = dataProviderService.parseDataProviderConfig(source).getProperties();
            Object dbType = props == null ? null : props.get("dbType");
            if (dbType != null) {
                String v = dbType.toString().trim().toLowerCase(Locale.ROOT);
                if (v.equals("mysql") || v.equals("doris") || v.equals("clickhouse")) {
                    return v;
                }
            }
        } catch (Exception ignored) {
        }
        return type;
    }

    private String dialectHints(String dialect) {
        switch (StringUtils.trimToEmpty(dialect).toLowerCase(Locale.ROOT)) {
            case "clickhouse":
                return "SQL Dialect: ClickHouse. Always qualify tables as <database>.<table>. Use now(), toDate/toDateTime, toStartOfMonth for month grouping. Must include LIMIT. Avoid MySQL DATE_FORMAT.";
            case "doris":
                return "SQL Dialect: Doris (MySQL-like). Always qualify tables as `<database>`.`<table>` (do not rely on a default database). Prefer simple JOIN + GROUP BY + ORDER BY. Must include LIMIT.";
            case "mysql":
                return "SQL Dialect: MySQL. Always qualify tables as `<database>`.`<table>` (do not rely on a default database). Use NOW(), DATE_FORMAT(col,'%Y-%m') if needed. Must include LIMIT. Avoid DATE_TRUNC and ILIKE.";
            default:
                return "SQL Dialect: " + dialect + ". Always qualify tables as <database>.<table>. Must include LIMIT.";
        }
    }

    private String extractJson(String content) {
        if (content == null) {
            return null;
        }
        String s = content.trim();
        int start = -1;
        int depth = 0;
        boolean inString = false;
        char quote = 0;
        boolean escape = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (start < 0) {
                if (c == '{' || c == '[') {
                    start = i;
                    depth = 1;
                }
                continue;
            }
            if (inString) {
                if (escape) {
                    escape = false;
                    continue;
                }
                if (c == '\\') {
                    escape = true;
                    continue;
                }
                if (c == quote) {
                    inString = false;
                }
                continue;
            }
            if (c == '"' || c == '\'') {
                inString = true;
                quote = c;
                continue;
            }
            if (c == '{' || c == '[') {
                depth++;
            } else if (c == '}' || c == ']') {
                depth--;
                if (depth == 0) {
                    return s.substring(start, i + 1).trim();
                }
            }
        }
        return s;
    }

    private String safe(String raw) {
        if (raw == null) {
            return null;
        }
        return raw.length() > 3000 ? raw.substring(0, 3000) : raw;
    }

    private static class PatternHolder {
        private static final java.util.regex.Pattern LIMIT = java.util.regex.Pattern.compile("\\blimit\\b", java.util.regex.Pattern.CASE_INSENSITIVE);
    }
}
