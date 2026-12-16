package com.lolance.memeservice.mapper;

import com.lolance.memeservice.model.Meme;
import com.lolance.memeservice.model.MemeComment;
import com.lolance.memeservice.model.MemeViralitySnapshot;
import com.lolance.memeservice.model.Tag;
import com.lolance.memeservice.dto.MemeAnalyticsResponse;
import com.lolance.memeservice.dto.MemeCommentResponse;
import com.lolance.memeservice.dto.MemeDetailResponse;
import com.lolance.memeservice.dto.MemeResponse;
import com.lolance.memeservice.dto.ViralitySnapshotResponse;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.springframework.beans.factory.annotation.Value;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Mapper(componentModel = "spring")
public abstract class MemeMapper {

    private String publicBaseUrl;

    @Value("${meme.public-base-url:http://localhost:8080}")
    void setPublicBaseUrl(String publicBaseUrl) {
        this.publicBaseUrl = publicBaseUrl.endsWith("/")
            ? publicBaseUrl.substring(0, publicBaseUrl.length() - 1)
            : publicBaseUrl;
    }

    @Mapping(target = "imageUrl", expression = "java(buildImageUrl(meme.getId()))")
    @Mapping(target = "tags", expression = "java(mapTags(meme.getTags()))")
    public abstract MemeResponse toResponse(Meme meme);

    public abstract ViralitySnapshotResponse toSnapshotResponse(MemeViralitySnapshot snapshot);

    public abstract List<ViralitySnapshotResponse> toSnapshotResponses(List<MemeViralitySnapshot> snapshots);

    public abstract MemeCommentResponse toCommentResponse(MemeComment comment);

    public MemeDetailResponse toDetailResponse(Meme meme, List<MemeViralitySnapshot> snapshots) {
        return new MemeDetailResponse(toResponse(meme), toSnapshotResponses(snapshots));
    }

    public MemeAnalyticsResponse toAnalyticsResponse(Meme meme, List<MemeViralitySnapshot> snapshots) {
        return new MemeAnalyticsResponse(
            meme.getId(),
            meme.getTicker(),
            meme.getViewsCount(),
            meme.getLikesCount(),
            meme.getRepostsCount(),
            meme.getCommentsCount(),
            meme.getViralityScore(),
            meme.getTrendPhase(),
            meme.getForecastScore(),
            meme.getForecastDirection(),
            toSnapshotResponses(snapshots)
        );
    }

    protected String buildImageUrl(UUID id) {
        return publicBaseUrl + "/api/v1/memes/" + id + "/image";
    }

    protected Set<String> mapTags(Set<Tag> tags) {
        if (tags == null || tags.isEmpty()) {
            return Set.of();
        }
        return tags.stream()
            .map(Tag::getName)
            .collect(Collectors.toUnmodifiableSet());
    }
}
