package com.digitalbanking.digital_banking_system.config;

import com.digitalbanking.digital_banking_system.sharding.ShardContextHolder;
import com.digitalbanking.digital_banking_system.sharding.ShardResolver;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.lang.NonNull;
import org.springframework.lang.Nullable;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

/**
 * Attaches X-Database-Shard header to REST JSON responses before the response body is committed,
 * making user_id mod 5 shard routing directly observable during testing (k6 / curl).
 */
@ControllerAdvice
public class ShardHeaderResponseAdvice implements ResponseBodyAdvice<Object> {

    @Override
    public boolean supports(@NonNull MethodParameter returnType,
                            @NonNull Class<? extends HttpMessageConverter<?>> converterType) {
        return true;
    }

    @Override
    public Object beforeBodyWrite(@Nullable Object body,
                                  @NonNull MethodParameter returnType,
                                  @NonNull MediaType selectedContentType,
                                  @NonNull Class<? extends HttpMessageConverter<?>> selectedConverterType,
                                  @NonNull ServerHttpRequest request,
                                  @NonNull ServerHttpResponse response) {
        Integer shard = ShardContextHolder.getLastUsedShard();
        if (shard != null) {
            response.getHeaders().set("X-Database-Shard", ShardResolver.shardName(shard));
        }
        return body;
    }
}
