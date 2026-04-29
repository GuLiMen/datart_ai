package datart.server.ai.service;

import datart.server.ai.dto.AiChatMessageDTO;
import datart.server.ai.dto.AiConversationSummary;

import java.util.List;

public interface AiChatHistoryService {

    String ensureConversation(String orgId, String userId, String sourceId, String database, String conversationId, String title);

    String appendMessage(String conversationId, String userId, String role, String content, String sql, String error);

    List<AiConversationSummary> listConversations(String orgId, String userId, String sourceId, String database);

    List<AiChatMessageDTO> listMessages(String orgId, String userId, String conversationId);

}