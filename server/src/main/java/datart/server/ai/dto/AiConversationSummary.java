package datart.server.ai.dto;

import lombok.Data;

import java.util.Date;

@Data
public class AiConversationSummary {

    private String id;

    private String title;

    private String sourceId;

    private String database;

    private Date updateTime;
}

