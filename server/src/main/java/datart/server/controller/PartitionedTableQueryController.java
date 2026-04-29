package datart.server.controller;

import datart.server.ai.dto.PartitionedTableQueryRequest;
import datart.server.ai.dto.PartitionedTableQueryResponse;
import datart.server.ai.service.PartitionedTableQueryService;
import datart.server.base.dto.ResponseData;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import org.springframework.web.bind.annotation.*;

@Api
@RestController
@RequestMapping(value = "/partitioned-tables")
public class PartitionedTableQueryController extends BaseController {

    private final PartitionedTableQueryService queryService;

    public PartitionedTableQueryController(PartitionedTableQueryService queryService) {
        this.queryService = queryService;
    }

    @ApiOperation(value = "Query date-partitioned tables by prefix+date range")
    @PostMapping(value = "/execute")
    public ResponseData<PartitionedTableQueryResponse> execute(@RequestBody PartitionedTableQueryRequest request) throws Exception {
        return ResponseData.success(queryService.execute(request));
    }
}

