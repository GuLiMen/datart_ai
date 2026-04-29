package datart.server.ai.service;

import datart.core.base.exception.Exceptions;
import datart.core.base.exception.ParamException;
import org.apache.commons.lang3.StringUtils;

import java.util.Locale;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

public class SqlSecurityValidator {

    private static final Set<String> FORBIDDEN_KEYWORDS = new HashSet<String>() {{
        add("insert");
        add("update");
        add("delete");
        add("drop");
        add("truncate");
        add("alter");
        add("create");
        add("replace");
        add("grant");
        add("revoke");
        add("commit");
        add("rollback");
        add("vacuum");
        add("analyze");
        add("optimize");
        add("load");
        add("unload");
        add("copy");
        add("attach");
        add("detach");
        add("call");
        add("set");
        add("show");
        add("use");
        add("kill");
        add("sleep");
        add("benchmark");
    }};

    public void validateReadOnly(String sql) {
        if (StringUtils.isBlank(sql)) {
            Exceptions.tr(ParamException.class, "error.param.empty", "sql");
        }
        String lower = normalize(sql);

        if (!lower.startsWith("select") && !lower.startsWith("with")) {
            Exceptions.msg("Only SELECT statements are allowed");
        }

        if (lower.contains(";")) {
            Exceptions.msg("Multiple statements are not allowed");
        }

        if (lower.contains("into outfile") || lower.contains("into dumpfile")) {
            Exceptions.msg("Forbidden keyword: into outfile");
        }
        if (lower.contains("load_file") || lower.contains("outfile")) {
            Exceptions.msg("Forbidden keyword: load_file");
        }

        for (String keyword : FORBIDDEN_KEYWORDS) {
            if (containsWord(lower, keyword)) {
                Exceptions.msg("Forbidden keyword: " + keyword);
            }
        }
    }

    private boolean containsWord(String sqlLower, String word) {
        return Pattern.compile("\\b" + Pattern.quote(word) + "\\b", Pattern.CASE_INSENSITIVE).matcher(sqlLower).find();
    }

    public boolean hasTopLevelLimit(String sql) {
        if (StringUtils.isBlank(sql)) {
            return false;
        }
        String s = sql.trim();
        if (s.endsWith(";")) {
            s = s.substring(0, s.length() - 1);
        }
        boolean inString = false;
        char quote = 0;
        boolean escape = false;
        int depth = 0;
        StringBuilder buf = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inString) {
                if (escape) {
                    escape = false;
                } else if (c == '\\') {
                    escape = true;
                } else if (c == quote) {
                    inString = false;
                }
                continue;
            }
            if (c == '\'' || c == '"') {
                inString = true;
                quote = c;
                continue;
            }
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth = Math.max(0, depth - 1);
            }
            if (depth != 0) {
                continue;
            }
            if (Character.isLetterOrDigit(c) || c == '_') {
                buf.append(Character.toLowerCase(c));
            } else {
                buf.append(' ');
            }
        }
        return Pattern.compile("\\blimit\\b").matcher(buf.toString()).find();
    }

    private String normalize(String sql) {
        String s = sql;
        s = s.replaceAll("(?s)/\\*.*?\\*/", " ");
        s = s.replaceAll("(?m)--.*?$", " ");
        s = s.replaceAll("(?m)#.*?$", " ");
        s = s.replaceAll("'([^'\\\\]|\\\\.|'')*'", "''");
        s = s.replaceAll("\"([^\"\\\\]|\\\\.)*\"", "\"\"");
        s = s.trim().toLowerCase(Locale.ROOT);
        while (s.startsWith("(") && s.endsWith(")")) {
            s = s.substring(1, s.length() - 1).trim();
        }
        return s;
    }
}
