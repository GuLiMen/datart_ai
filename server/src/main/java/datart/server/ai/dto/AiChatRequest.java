package datart.server.ai.dto;

import lombok.Data;

@Data
public class AiChatRequest {

    private String orgId;

    private String sourceId;

    private String database;

    private String question;

    private String conversationId;

}
