package com.example.propertyauction.auction.service;

import com.example.propertyauction.auction.AuctionSearch;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Component
public class AuctionSearchCache {
    private static final Logger logger = LoggerFactory.getLogger(AuctionSearchCache.class);
    private static final int MAX_CACHED_IDS = 500;
    private static final TypeReference<List<Long>> AUCTION_IDS = new TypeReference<>() {};

    private final StringRedisTemplate redis;
    private final JsonMapper json;
    private final boolean enabled;
    private final Duration ttl;
    private final String keyPrefix;

    public AuctionSearchCache(StringRedisTemplate redis, JsonMapper json,
                              @Value("${auction.search-cache.enabled}") boolean enabled,
                              @Value("${auction.search-cache.ttl}") Duration ttl,
                              @Value("${auction.search-cache.key-prefix}") String keyPrefix) {
        this.redis = redis;
        this.json = json;
        this.enabled = enabled;
        this.ttl = ttl;
        this.keyPrefix = keyPrefix;
    }

    boolean enabled() {
        return enabled;
    }

    String key(String revision, AuctionSearch search) {
        try {
            var digest = MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(search));
            return keyPrefix + ":" + revision + ":" + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    Optional<List<Long>> getIds(String key) {
        try {
            String value = redis.opsForValue().get(key);
            if (value == null) {
                return Optional.empty();
            }
            List<Long> ids = json.readValue(value, AUCTION_IDS);
            if (ids != null && ids.size() <= MAX_CACHED_IDS && ids.stream().allMatch(id -> id != null && id > 0)) {
                return Optional.of(ids);
            }
        } catch (DataAccessException | JacksonException exception) {
            logger.debug("Could not read auction search cache", exception);
        }
        return Optional.empty();
    }

    void putIds(String key, List<Long> ids) {
        if (ids.size() > MAX_CACHED_IDS) {
            return;
        }
        try {
            redis.opsForValue().set(key, json.writeValueAsString(ids), ttl);
        } catch (DataAccessException | JacksonException exception) {
            logger.debug("Could not write auction search cache", exception);
        }
    }
}
