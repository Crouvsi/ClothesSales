package com.ecommerce.server.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;

@Service
public class TokenDenylistService {
    private static final Logger log = LoggerFactory.getLogger(TokenDenylistService.class);
    private static final String KEY_PREFIX = "revoked-token:";

    private final StringRedisTemplate redis;

    public TokenDenylistService(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public void revoke(String token, Duration ttl) {
        if (ttl.isZero() || ttl.isNegative()) {
            return;
        }
        redis.opsForValue().set(key(token), "1", ttl);
    }

    public boolean isRevoked(String token) {
        try {
            return Boolean.TRUE.equals(redis.hasKey(key(token)));
        } catch (Exception e) {
            // Authentication should keep working if Redis is temporarily unavailable.
            log.warn("Could not check token denylist in Redis: {}", e.getMessage());
            return false;
        }
    }

    private String key(String token) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8));
            return KEY_PREFIX + HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
