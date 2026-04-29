package datart.server.ai.dto;

import datart.core.data.provider.Dataframe;
import lombok.Data;

import java.util.Map;

@Data
public class AiChatResponse {

    private String dialect;

    private String conversationId;

    private AiTableSelection tableSelection;

    private String sql;

    private Dataframe dataframe;

    private String explanation;

    private Object chartSuggestion;

    private Map<String, String> columnLabels;

}
