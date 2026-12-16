package io.lolance.notification.api;

import io.lolance.notification.config.NotificationProperties;
import io.lolance.notification.digest.DigestEnqueuer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;

@RestController
@RequestMapping("/admin/digest")
public class AdminDigestController {

    private static final Logger log = LoggerFactory.getLogger(AdminDigestController.class);

    private final DigestEnqueuer enqueuer;
    private final NotificationProperties props;

    public AdminDigestController(DigestEnqueuer enqueuer, NotificationProperties props) {
        this.enqueuer = enqueuer;
        this.props = props;
    }

    @PostMapping("/run")
    public ResponseEntity<DigestRunResponse> runDigest(@RequestParam(required = false) String day) {
        String digestDay = day != null ? day : LocalDate.now(props.digest().zone()).toString();
        log.info("event=admin_call action=digest_run digestDay={}", digestDay);
        int count = enqueuer.enqueueImmediate(digestDay);
        return ResponseEntity.ok(new DigestRunResponse(digestDay, count));
    }

    public record DigestRunResponse(String digestDay, int enqueuedCount) {}
}
