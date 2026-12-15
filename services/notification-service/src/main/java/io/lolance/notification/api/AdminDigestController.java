package io.lolance.notification.api;

import io.lolance.notification.digest.DigestEnqueuer;
import io.lolance.notification.digest.DigestScheduler;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/admin/digest")
public class AdminDigestController {

    private final DigestEnqueuer enqueuer;
    private final DigestScheduler scheduler;

    public AdminDigestController(DigestEnqueuer enqueuer, DigestScheduler scheduler) {
        this.enqueuer = enqueuer;
        this.scheduler = scheduler;
    }

    @PostMapping("/run")
    public ResponseEntity<DigestRunResponse> runDigest(@RequestParam(required = false) String day) {
        String digestDay = day != null ? day : java.time.LocalDate.now().toString();
        int count = enqueuer.enqueueScheduled(digestDay);
        return ResponseEntity.ok(new DigestRunResponse(digestDay, count));
    }

    public record DigestRunResponse(String digestDay, int notificationsEnqueued) {}
}