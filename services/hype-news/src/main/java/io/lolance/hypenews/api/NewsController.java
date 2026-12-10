package io.lolance.hypenews.api;

import io.lolance.hypenews.api.dto.CreateNewsRequest;
import io.lolance.hypenews.api.dto.GetNewsRequest;
import io.lolance.hypenews.api.dto.NewsLatencyConfig;
import io.lolance.hypenews.api.dto.PageNewsResponse;
import io.lolance.hypenews.model.News;
import io.lolance.hypenews.service.InvalidNewsQueryException;
import io.lolance.hypenews.service.NewsLatency;
import io.lolance.hypenews.service.NewsService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class NewsController {

    private final NewsService newsService;
    private final NewsLatency newsLatency;

    @PostMapping("/admin/news")
    public ResponseEntity<News> createNews(@Valid @RequestBody CreateNewsRequest createNewsRequest) {
        return ResponseEntity.ok(newsService.createNews(createNewsRequest));
    }

    @GetMapping("/news")
    public ResponseEntity<PageNewsResponse> getNews(
            @RequestParam(name = "after", required = false) String after,
            @RequestParam(name = "limit", defaultValue = "20") int limit) throws InterruptedException {
        newsLatency.await();
        return ResponseEntity.ok(newsService.getNewsAfter(new GetNewsRequest(after, limit)));
    }

    @PostMapping("/admin/config")
    public NewsLatencyConfig configureLatency(@Valid
                                                  @RequestBody NewsLatencyConfig config) {
        newsLatency.configure(config.latencyMs());
        return config;
    }

    @ExceptionHandler(InvalidNewsQueryException.class)
    public ProblemDetail handleInvalidNewsQuery(InvalidNewsQueryException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
    }
}
