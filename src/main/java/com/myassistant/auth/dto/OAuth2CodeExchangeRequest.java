package com.myassistant.auth.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * 소셜 로그인 1회용 코드를 JWT로 교환하는 요청 본문
 *
 * @param code 로그인 성공 리다이렉트 URL(?code=)로 받은 1회용 코드
 */
public record OAuth2CodeExchangeRequest(

    @NotBlank(message = "로그인 코드가 없습니다")
    String code
) {}
