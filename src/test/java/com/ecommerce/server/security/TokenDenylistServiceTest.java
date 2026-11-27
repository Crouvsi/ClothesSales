package com.ecommerce.server.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TokenDenylistServiceTest {
    private StringRedisTemplate redis;
    private ValueOperations<String, String> values;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        redis = mock(StringRedisTemplate.class);
        values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
    }

    @Test
    void revokesTokenUsingHashAndRemainingTtl() {
        TokenDenylistService service = new TokenDenylistService(redis);
        Duration ttl = Duration.ofMinutes(5);

        service.revoke("my-token", ttl);

        ArgumentCaptor<String> keyCaptor = ArgumentCaptor.forClass(String.class);
        verify(values).set(keyCaptor.capture(), eq("1"), eq(ttl));
        String key = keyCaptor.getValue();
        assertTrue(key.startsWith("revoked-token:"));
        assertFalse(key.contains("my-token"));
    }

    @Test
    void skipsExpiredTokens() {
        TokenDenylistService service = new TokenDenylistService(redis);

        service.revoke("my-token", Duration.ZERO);

        verify(values, never()).set(anyString(), anyString(), any(Duration.class));
    }

    @Test
    void failsOpenWhenRedisIsUnavailable() {
        when(redis.hasKey(anyString())).thenThrow(new RedisConnectionFailureException("down"));
        TokenDenylistService service = new TokenDenylistService(redis);

        assertFalse(service.isRevoked("my-token"));
    }
}
