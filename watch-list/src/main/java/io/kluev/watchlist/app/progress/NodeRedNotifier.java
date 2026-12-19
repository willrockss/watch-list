package io.kluev.watchlist.app.progress;

import io.kluev.watchlist.infra.config.props.NodeRedIntegrationProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.client.RestClient;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

@Slf4j
@RequiredArgsConstructor
public class NodeRedNotifier {

    private final RestClient restClient;
    private final NodeRedIntegrationProperties properties;

    public String sendNotification(String videoPath) {
        try {
            var notificationTextParam = URLEncoder.encode(videoPath + " should be marked as watched", StandardCharsets.UTF_8);
            var resp = restClient
                    .post()
                    .uri(properties.getUrl() + "/show-notification?text=" + notificationTextParam)
                    .retrieve()
                    .toEntity(String.class);
            if (resp.getStatusCode().isError()) {
                return resp.getBody();
            }
            return null;
        } catch (Exception e) {
            log.error("Unable to send notification", e);
            return "Unable to send notification due to " + e.getMessage();
        }
    }
}