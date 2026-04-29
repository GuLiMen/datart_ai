package datart.server.ai.dto;

import datart.core.data.provider.Dataframe;
import lombok.Data;

import java.util.List;

@Data
public class PartitionedTableQueryResponse {

    private String dialect;

    private List<String> tables;

    private String sql;

    private Dataframe dataframe;
}

