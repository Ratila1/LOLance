package io.lolance.hypenews.model;


import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CurrentTimestamp;
import org.hibernate.annotations.Generated;

import java.time.Instant;
import java.util.UUID;

@NoArgsConstructor
@AllArgsConstructor
@Getter
@Setter
@Builder
@Entity
@Table(name = "news")
public class News {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID newsId;

    @Generated
    @JsonIgnore
    private Long position;

    private String externalMemeId;

    @Enumerated(EnumType.STRING)
    private NewsType type;

    private String headline;

    private String description;

    @CurrentTimestamp
    private Instant publishedAt;

}
