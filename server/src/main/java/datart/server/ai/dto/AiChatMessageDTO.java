package datart.server.ai.dto;

import lombok.Data;

import java.util.Date;

@Data
public class AiChatMessageDTO {

    private String id;

    private String conversationId;

    private String role;

    private String content;

    private String sql;

    private String error;

    private Date createTime;
}

