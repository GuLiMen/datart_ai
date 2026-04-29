package datart.server.ai.service;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import datart.core.base.exception.Exceptions;
import datart.core.base.exception.ParamException;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.http.*;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;

import java.util.List;
import java.util.Map;

@Slf4j
public class OpenAiCompatibleClient {

    public OpenAiCompatibleClient() {
    }

    public String chatCompletion(String baseUrl,
                                 String endpointPath,
                                 String apiKey,
                                 String model,
                                 List<Map<String, String>> messages,
                                 int timeoutMs) {
        if (StringUtils.isBlank(baseUrl)) {
            Exceptions.tr(ParamException.class, "error.param.empty", "datart.ai.base-url");
        }
        if (StringUtils.isBlank(apiKey)) {
            Exceptions.tr(ParamException.class, "error.param.empty", "datart.ai.api-key");
        }
        if (StringUtils.isBlank(model)) {
            Exceptions.tr(ParamException.class, "error.param.empty", "datart.ai.model");
        }

        String url = StringUtils.removeEnd(baseUrl, "/") + StringUtils.prependIfMissing(endpointPath, "/");
        JSONObject payload = new JSONObject();
        payload.put("model", model);
        payload.put("temperature", 0);
        payload.put("messages", messages);

        try {
            SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
            requestFactory.setConnectTimeout(Math.max(timeoutMs, 1));
            requestFactory.setReadTimeout(Math.max(timeoutMs, 1));
            RestTemplate restTemplate = new RestTemplate(requestFactory);

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("Authorization", "Bearer " + apiKey);
            HttpEntity<String> entity = new HttpEntity<>(payload.toJSONString(), headers);

            ResponseEntity<String> response = restTemplate.exchange(url, HttpMethod.POST, entity, String.class);
            if (!response.getStatusCode().is2xxSuccessful()) {
                log.warn("ai request failed, status: {}, body: {}", response.getStatusCodeValue(), safeBody(response.getBody()));
                Exceptions.msg("AI request failed, status " + response.getStatusCodeValue());
            }

            JSONObject json = JSON.parseObject(response.getBody());
            JSONArray choices = json.getJSONArray("choices");
            if (choices == null || choices.isEmpty()) {
                Exceptions.msg("AI response missing choices");
            }
            JSONObject message = choices.getJSONObject(0).getJSONObject("message");
            if (message == null) {
                Exceptions.msg("AI response missing message");
            }
            String content = message.getString("content");
            if (StringUtils.isBlank(content)) {
                Exceptions.msg("AI response empty content");
            }
            return content;
        } catch (Exception e) {
            Exceptions.e(e);
            return null;
        }
    }

    private String safeBody(String body) {
        if (body == null) {
            return null;
        }
        return body.length() > 3000 ? body.substring(0, 3000) : body;
    }
}
