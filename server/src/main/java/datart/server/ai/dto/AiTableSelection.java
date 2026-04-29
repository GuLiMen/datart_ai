package datart.server.ai.dto;

import lombok.Data;

import java.util.List;

@Data
public class AiTableSelection {

    private List<AiSelectedTable> tables;

    private List<String> assumptions;

    private Boolean needClarification;

    private String clarifyingQuestion;

}
