package datart.server.ai.service.impl;

import datart.core.base.exception.Exceptions;
import datart.core.base.exception.ParamException;
import datart.core.common.UUIDGenerator;
import datart.server.ai.dto.AiChatMessageDTO;
import datart.server.ai.dto.AiConversationSummary;
import datart.server.ai.service.AiChatHistoryService;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.util.Date;
import java.util.List;

@Service
public class AiChatHistoryServiceImpl implements AiChatHistoryService {

    private final JdbcTemplate jdbcTemplate;

    @Value("${datart.ai.chat.max-messages-per-conversation:50}")
    private int maxMessagesPerConversation;

    @Value("${datart.ai.chat.max-conversations:50}")
    private int maxConversations;

    public AiChatHistoryServiceImpl(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    @Transactional
    public String ensureConversation(String orgId,
                                     String userId,
                                     String sourceId,
                                     String database,
                                     String conversationId,
                                     String title) {
        if (StringUtils.isBlank(orgId)) {
            Exceptions.tr(ParamException.class, "error.param.empty", "orgId");
        }
        if (StringUtils.isBlank(userId)) {
            Exceptions.tr(ParamException.class, "error.param.empty", "userId");
        }
        if (StringUtils.isBlank(conversationId)) {
            String id = UUIDGenerator.generate();
            jdbcTemplate.update("INSERT INTO ai_chat_conversation (id, org_id, user_id, source_id, `database`, title, create_by, create_time, update_by, update_time) VALUES (?,?,?,?,?,?,?,NOW(),?,NOW())",
                    id, orgId, userId, sourceId, database, StringUtils.left(StringUtils.defaultString(title), 255), userId, userId);
            trimConversations(orgId, userId);
            return id;
        }
        Long count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ai_chat_conversation WHERE id=? AND org_id=? AND user_id=?",
                Long.class, conversationId, orgId, userId);
        if (count == null || count == 0) {
            Exceptions.msg("Conversation not found");
        }
        if (StringUtils.isNotBlank(title)) {
            jdbcTemplate.update("UPDATE ai_chat_conversation SET title=?, update_by=?, update_time=NOW() WHERE id=?",
                    StringUtils.left(StringUtils.defaultString(title), 255), userId, conversationId);
        } else {
            jdbcTemplate.update("UPDATE ai_chat_conversation SET update_by=?, update_time=NOW() WHERE id=?",
                    userId, conversationId);
        }
        return conversationId;
    }

    @Override
    @Transactional
    public String appendMessage(String conversationId,
                                String userId,
                                String role,
                                String content,
                                String sql,
                                String error) {
        if (StringUtils.isBlank(conversationId)) {
            Exceptions.tr(ParamException.class, "error.param.empty", "conversationId");
        }
        String id = UUIDGenerator.generate();
        jdbcTemplate.update("INSERT INTO ai_chat_message (id, conversation_id, role, content, `sql`, error, meta, create_by, create_time) VALUES (?,?,?,?,?,?,NULL,?,NOW())",
                id, conversationId, StringUtils.defaultString(role), content, sql, error, userId);
        trimMessages(conversationId);
        jdbcTemplate.update("UPDATE ai_chat_conversation SET update_by=?, update_time=NOW() WHERE id=?",
                userId, conversationId);
        return id;
    }

    @Override
    public List<AiConversationSummary> listConversations(String orgId, String userId, String sourceId, String database) {
        StringBuilder sql = new StringBuilder("SELECT id, title, source_id, `database`, update_time FROM ai_chat_conversation WHERE org_id=? AND user_id=?");
        Object[] args;
        if (StringUtils.isNotBlank(sourceId) && StringUtils.isNotBlank(database)) {
            sql.append(" AND source_id=? AND `database`=?");
            args = new Object[]{orgId, userId, sourceId, database};
        } else if (StringUtils.isNotBlank(sourceId)) {
            sql.append(" AND source_id=?");
            args = new Object[]{orgId, userId, sourceId};
        } else if (StringUtils.isNotBlank(database)) {
            sql.append(" AND `database`=?");
            args = new Object[]{orgId, userId, database};
        } else {
            args = new Object[]{orgId, userId};
        }
        sql.append(" ORDER BY update_time DESC LIMIT ").append(Math.max(maxConversations, 1));

        return jdbcTemplate.query(sql.toString(), args, (rs, rowNum) -> {
            AiConversationSummary s = new AiConversationSummary();
            s.setId(rs.getString("id"));
            s.setTitle(rs.getString("title"));
            s.setSourceId(rs.getString("source_id"));
            s.setDatabase(rs.getString("database"));
            Timestamp ts = rs.getTimestamp("update_time");
            s.setUpdateTime(ts == null ? null : new Date(ts.getTime()));
            return s;
        });
    }

    @Override
    public List<AiChatMessageDTO> listMessages(String orgId, String userId, String conversationId) {
        Long count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ai_chat_conversation WHERE id=? AND org_id=? AND user_id=?",
                Long.class, conversationId, orgId, userId);
        if (count == null || count == 0) {
            Exceptions.msg("Conversation not found");
        }
        String sql = "SELECT id, conversation_id, role, content, `sql`, error, create_time FROM ai_chat_message WHERE conversation_id=? ORDER BY create_time ASC LIMIT ?";
        return jdbcTemplate.query(sql, new Object[]{conversationId, Math.max(maxMessagesPerConversation, 1)}, (rs, rowNum) -> {
            AiChatMessageDTO m = new AiChatMessageDTO();
            m.setId(rs.getString("id"));
            m.setConversationId(rs.getString("conversation_id"));
            m.setRole(rs.getString("role"));
            m.setContent(rs.getString("content"));
            m.setSql(rs.getString("sql"));
            m.setError(rs.getString("error"));
            Timestamp ts = rs.getTimestamp("create_time");
            m.setCreateTime(ts == null ? null : new Date(ts.getTime()));
            return m;
        });
    }

    private void trimMessages(String conversationId) {
        Integer extra = jdbcTemplate.queryForObject("SELECT GREATEST(COUNT(*) - ?, 0) FROM ai_chat_message WHERE conversation_id=?",
                Integer.class, Math.max(maxMessagesPerConversation, 1), conversationId);
        if (extra == null || extra <= 0) {
            return;
        }
        jdbcTemplate.update("DELETE FROM ai_chat_message WHERE conversation_id=? ORDER BY create_time ASC LIMIT ?",
                conversationId, extra);
    }

    private void trimConversations(String orgId, String userId) {
        Integer extra = jdbcTemplate.queryForObject("SELECT GREATEST(COUNT(*) - ?, 0) FROM ai_chat_conversation WHERE org_id=? AND user_id=?",
                Integer.class, Math.max(maxConversations, 1), orgId, userId);
        if (extra == null || extra <= 0) {
            return;
        }
        List<String> ids = jdbcTemplate.queryForList("SELECT id FROM ai_chat_conversation WHERE org_id=? AND user_id=? ORDER BY update_time ASC LIMIT ?",
                String.class, orgId, userId, extra);
        if (ids == null || ids.isEmpty()) {
            return;
        }
        for (String id : ids) {
            jdbcTemplate.update("DELETE FROM ai_chat_message WHERE conversation_id=?", id);
            jdbcTemplate.update("DELETE FROM ai_chat_conversation WHERE id=?", id);
        }
    }
}