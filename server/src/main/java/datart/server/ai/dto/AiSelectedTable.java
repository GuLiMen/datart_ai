package datart.server.ai.dto;

import lombok.Data;

@Data
public class AiSelectedTable {

    private String name;

    private Double confidence;

    private String reason;

}
