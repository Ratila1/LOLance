package io.lolance.hypenews.service;


import io.lolance.hypenews.api.dto.CreateNewsRequest;
import io.lolance.hypenews.api.dto.GetNewsRequest;
import io.lolance.hypenews.api.dto.PageNewsResponse;
import io.lolance.hypenews.model.News;
import io.lolance.hypenews.repository.NewsRepository;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;

import java.util.List;


@Service
@RequiredArgsConstructor
public class NewsServiceImpl implements NewsService {

    private final NewsRepository newsRepository;

    @Override
    @Transactional
    public News createNews(CreateNewsRequest request) {
        News news = News.builder()
                .externalMemeId(request.externalMemeId())
                .description(request.description())
                .headline(request.headline())
                .type(request.type())
                .build();
        return newsRepository.save(news);
    }

    @Override
    public PageNewsResponse getNewsAfter(GetNewsRequest request) {
        if (request.limit() < 1) {
            throw new InvalidNewsQueryException("limit must be positive");
        }

        String after = request.after();
        long afterPosition = parseAfterPosition(after);
        List<News> items = newsRepository.findByPositionGreaterThanOrderByPositionAsc(
                afterPosition, Limit.of(request.limit()));
        String nextCursor = items.isEmpty() ? after : "n-" + items.getLast().getPosition();
        return new PageNewsResponse(items, nextCursor);
    }

    private long parseAfterPosition(String after) {
        if (after == null) {
            return 0L;
        }
        if (!after.matches("n-[0-9]+")) {
            throw new InvalidNewsQueryException("Invalid news cursor");
        }

        try {
            return Long.parseLong(after.substring(2));
        } catch (NumberFormatException exception) {
            throw new InvalidNewsQueryException("News cursor position is out of range", exception);
        }
    }
}
