package datart.server.ai.dto;

import lombok.Data;

@Data
public class PartitionedTableQueryRequest {

    private String sourceId;

    private String database;

    private String tablePrefix;

    private String startDate;

    private String endDate;

    private String selectColumns;

    private String where;

    private Integer limit;
}

