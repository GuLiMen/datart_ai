package datart.server.ai.service;

import datart.core.base.exception.Exceptions;
import datart.core.base.exception.ParamException;
import datart.core.data.provider.Dataframe;
import datart.core.data.provider.ScriptType;
import datart.core.entity.Source;
import datart.server.ai.dto.PartitionedTableQueryRequest;
import datart.server.ai.dto.PartitionedTableQueryResponse;
import datart.server.base.params.TestExecuteParam;
import datart.server.service.DataProviderService;
import datart.server.service.SourceService;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
public class PartitionedTableQueryService {

    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final Pattern IDENT = Pattern.compile("^[A-Za-z0-9_]+$");

    private final DataProviderService dataProviderService;
    private final SourceService sourceService;
    private final SqlSecurityValidator sqlSecurityValidator;

    @Value("${datart.ai.query.default-limit:1000}")
    private int defaultLimit;

    @Value("${datart.ai.schema.max-tables:200}")
    private int maxTables;

    public PartitionedTableQueryService(DataProviderService dataProviderService, SourceService sourceService) {
        this.dataProviderService = dataProviderService;
        this.sourceService = sourceService;
        this.sqlSecurityValidator = new SqlSecurityValidator();
    }

    public PartitionedTableQueryResponse execute(PartitionedTableQueryRequest request) throws Exception {
        validateRequest(request);

        Source source = sourceService.retrieve(request.getSourceId());
        String dialect = resolveDialect(source);

        LocalDate start = parseDate(request.getStartDate());
        LocalDate end = parseDate(request.getEndDate());
        if (end.isBefore(start)) {
            Exceptions.tr(ParamException.class, "error.param.invalid", "endDate");
        }

        Set<String> existed = dataProviderService.readTables(request.getSourceId(), request.getDatabase());
        if (existed == null || existed.isEmpty()) {
            Exceptions.msg("No tables in database " + request.getDatabase());
        }

        List<String> tables = listTablesInRange(request.getTablePrefix(), start, end, existed)
                .stream()
                .limit(Math.max(maxTables, 1))
                .collect(Collectors.toList());

        if (tables.isEmpty()) {
            Exceptions.msg("No tables matched in date range");
        }

        String columns = StringUtils.isBlank(request.getSelectColumns()) ? "*" : request.getSelectColumns().trim();
        String where = StringUtils.trimToEmpty(request.getWhere());
        Integer limit = request.getLimit() == null ? null : Math.max(request.getLimit(), 1);
        int finalLimit = limit == null ? Math.max(defaultLimit, 1) : limit;

        String sql = buildUnionSql(dialect, request.getDatabase(), tables, columns, where, finalLimit);
        sqlSecurityValidator.validateReadOnly(sql);

        Dataframe dataframe = executeSql(request.getSourceId(), sql, finalLimit);

        PartitionedTableQueryResponse resp = new PartitionedTableQueryResponse();
        resp.setDialect(dialect);
        resp.setTables(tables);
        resp.setSql(sql);
        resp.setDataframe(dataframe);
        return resp;
    }

    private void validateRequest(PartitionedTableQueryRequest request) {
        if (request == null) {
            Exceptions.msg("Request is empty");
        }
        if (StringUtils.isBlank(request.getSourceId())) {
            Exceptions.tr(ParamException.class, "error.param.empty", "sourceId");
        }
        if (StringUtils.isBlank(request.getDatabase())) {
            Exceptions.tr(ParamException.class, "error.param.empty", "database");
        }
        if (StringUtils.isBlank(request.getTablePrefix())) {
            Exceptions.tr(ParamException.class, "error.param.empty", "tablePrefix");
        }
        if (StringUtils.isBlank(request.getStartDate())) {
            Exceptions.tr(ParamException.class, "error.param.empty", "startDate");
        }
        if (StringUtils.isBlank(request.getEndDate())) {
            Exceptions.tr(ParamException.class, "error.param.empty", "endDate");
        }
        if (!IDENT.matcher(request.getDatabase().trim()).matches()) {
            Exceptions.msg("Invalid database name");
        }
        if (!IDENT.matcher(request.getTablePrefix().trim()).matches()) {
            Exceptions.msg("Invalid tablePrefix");
        }
        if (StringUtils.isNotBlank(request.getSelectColumns())) {
            String cols = request.getSelectColumns().toLowerCase(Locale.ROOT);
            if (cols.contains(";") || cols.contains("--") || cols.contains("/*") || cols.contains("*/")) {
                Exceptions.msg("Invalid selectColumns");
            }
        }
        if (StringUtils.isNotBlank(request.getWhere())) {
            String w = request.getWhere().toLowerCase(Locale.ROOT);
            if (w.contains(";") || w.contains("--") || w.contains("/*") || w.contains("*/")) {
                Exceptions.msg("Invalid where");
            }
        }
    }

    private LocalDate parseDate(String yyyyMMdd) {
        try {
            return LocalDate.parse(yyyyMMdd.trim(), DATE_FMT);
        } catch (DateTimeParseException e) {
            Exceptions.msg("Invalid date format, expected yyyyMMdd");
            return null;
        }
    }

    private List<String> listTablesInRange(String prefix, LocalDate start, LocalDate end, Set<String> existedTables) {
        List<String> result = new ArrayList<>();
        LocalDate d = start;
        while (!d.isAfter(end)) {
            String table = prefix + d.format(DATE_FMT);
            if (existedTables.contains(table)) {
                result.add(table);
            }
            d = d.plusDays(1);
        }
        return result;
    }

    private String buildUnionSql(String dialect,
                                String database,
                                List<String> tables,
                                String columns,
                                String where,
                                int limit) {
        String db = quote(database, dialect);
        StringBuilder sb = new StringBuilder();
        sb.append("SELECT ").append(columns).append(" FROM (");
        boolean first = true;
        for (String t : tables) {
            if (!IDENT.matcher(t).matches()) {
                Exceptions.msg("Invalid table name");
            }
            if (!first) {
                sb.append(" UNION ALL ");
            }
            first = false;
            sb.append("SELECT ").append(columns).append(" FROM ").append(db).append(".").append(quote(t, dialect));
            if (StringUtils.isNotBlank(where)) {
                sb.append(" WHERE ").append(where.trim());
            }
        }
        sb.append(") t LIMIT ").append(limit);
        return sb.toString();
    }

    private Dataframe executeSql(String sourceId, String sql, int size) throws Exception {
        TestExecuteParam param = new TestExecuteParam();
        param.setSourceId(sourceId);
        param.setScript(sql);
        param.setScriptType(ScriptType.SQL);
        param.setSize(size);
        return dataProviderService.testExecute(param);
    }

    private String resolveDialect(Source source) {
        if (source == null) {
            return "unknown";
        }
        String type = StringUtils.trimToEmpty(source.getType()).toLowerCase(Locale.ROOT);
        if (type.equals("mysql") || type.equals("doris") || type.equals("clickhouse")) {
            return type;
        }
        return type;
    }

    private String quote(String ident, String dialect) {
        if ("clickhouse".equalsIgnoreCase(dialect) || "mysql".equalsIgnoreCase(dialect) || "doris".equalsIgnoreCase(dialect)) {
            return "`" + ident + "`";
        }
        return ident;
    }
}

