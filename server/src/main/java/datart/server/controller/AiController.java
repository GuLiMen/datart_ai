package datart.server.controller;

import datart.server.ai.dto.AiChatRequest;
import datart.server.ai.dto.AiChatResponse;
import datart.server.ai.dto.AiChatMessageDTO;
import datart.server.ai.dto.AiConversationSummary;
import datart.server.ai.service.AiChatService;
import datart.server.ai.service.AiChatHistoryService;
import datart.server.base.dto.ResponseData;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Api
@RestController
@RequestMapping(value = "/ai")
public class AiController extends BaseController {

    private final AiChatService aiChatService;
    private final AiChatHistoryService aiChatHistoryService;

    public AiController(AiChatService aiChatService, AiChatHistoryService aiChatHistoryService) {
        this.aiChatService = aiChatService;
        this.aiChatHistoryService = aiChatHistoryService;
    }

    @ApiOperation(value = "AI ChatBI: natural language to SQL and execute")
    @PostMapping(value = "/chat")
    public ResponseData<AiChatResponse> chat(@RequestBody AiChatRequest request) throws Exception {
        return ResponseData.success(aiChatService.chat(request, getCurrentUser().getId()));
    }

    @ApiOperation(value = "List AI conversations")
    @GetMapping(value = "/conversations")
    public ResponseData<List<AiConversationSummary>> conversations(@RequestParam String orgId,
                                                                   @RequestParam(required = false) String sourceId,
                                                                   @RequestParam(required = false) String database) {
        return ResponseData.success(aiChatHistoryService.listConversations(orgId, getCurrentUser().getId(), sourceId, database));
    }

    @ApiOperation(value = "List AI conversation messages")
    @GetMapping(value = "/conversations/{conversationId}/messages")
    public ResponseData<List<AiChatMessageDTO>> messages(@PathVariable String conversationId,
                                                         @RequestParam String orgId) {
        return ResponseData.success(aiChatHistoryService.listMessages(orgId, getCurrentUser().getId(), conversationId));
    }
}
