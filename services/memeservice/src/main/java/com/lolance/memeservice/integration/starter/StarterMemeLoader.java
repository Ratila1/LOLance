package com.lolance.memeservice.integration.starter;

import com.lolance.memeservice.model.enums.MemeSource;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.sql.Array;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Component
@RequiredArgsConstructor
public class StarterMemeLoader {

    private static final String SELECT_STARTER_MEMES_SQL = """
        SELECT id, ticker, title, description, tags, content_type, phash, image_data, source
        FROM starter_memes
        ORDER BY created_at ASC
        """;

    private final StarterDbProperties properties;
    private final StarterMemeImportService importService;

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        if (!properties.isEnabled() || properties.getUrl() == null || properties.getUrl().isBlank()) {
            return;
        }
        syncStarterMemes();
    }

    public int syncStarterMemes() {
        if (properties.getUrl() == null || properties.getUrl().isBlank()) {
            return 0;
        }

        int imported = 0;
        try (
            Connection connection = DriverManager.getConnection(
                properties.getUrl(),
                properties.getUsername(),
                properties.getPassword()
            );
            PreparedStatement statement = connection.prepareStatement(SELECT_STARTER_MEMES_SQL);
            ResultSet rs = statement.executeQuery()
        ) {
            while (rs.next()) {
                StarterMemeRow row = mapRow(rs);
                if (importService.importIfAbsent(row)) {
                    imported++;
                }
            }
            if (imported > 0) {
                log.info("Imported {} starter memes from starter-db", imported);
            }
        } catch (SQLException ex) {
            log.warn("Could not load starter memes from {}: {}", properties.getUrl(), ex.getMessage());
        }
        return imported;
    }

    private StarterMemeRow mapRow(ResultSet rs) throws SQLException {
        UUID id = rs.getObject("id", UUID.class);
        String ticker = rs.getString("ticker");
        String title = rs.getString("title");
        String description = rs.getString("description");
        Set<String> tags = extractTags(rs.getArray("tags"));
        String contentType = rs.getString("content_type");
        String phash = rs.getString("phash");
        byte[] imageData = rs.getBytes("image_data");
        MemeSource source = parseSource(rs.getString("source"));
        return new StarterMemeRow(id, ticker, title, description, tags, contentType, imageData, phash, source);
    }

    private static Set<String> extractTags(Array sqlArray) throws SQLException {
        if (sqlArray == null) {
            return Set.of();
        }
        Object array = sqlArray.getArray();
        if (array instanceof String[] strings) {
            return new HashSet<>(Arrays.asList(strings));
        }
        return Set.of();
    }

    private static MemeSource parseSource(String raw) {
        if (raw == null || raw.isBlank()) {
            return MemeSource.STARTER;
        }
        try {
            return MemeSource.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            return MemeSource.STARTER;
        }
    }
}
