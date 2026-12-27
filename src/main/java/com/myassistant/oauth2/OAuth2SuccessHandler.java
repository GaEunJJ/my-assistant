package com.myassistant.oauth2;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.server.WebFilterExchange;
import org.springframework.security.web.server.authentication.ServerAuthenticationSuccessHandler;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;
import reactor.core.publisher.Mono;

import java.net.URI;

/**
 * OAuth2 로그인 성공 시 1회용 로그인 코드를 발급하고 프론트엔드로 리다이렉트하는 핸들러.
 * - JWT를 URL(?token=)에 직접 싣으면 방문 기록 · 접속 로그 · 화면 공유에 24시간짜리 로그인 토큰이 노출된다
 * - 대신 30초 동안 한 번만 쓸 수 있는 코드(?code=)를 싣고, 프런트가 POST /api/auth/oauth2/token으로 JWT와 교환한다
 */
@Component
@RequiredArgsConstructor
public class OAuth2SuccessHandler implements ServerAuthenticationSuccessHandler {

  private final OAuth2LoginCodeStore loginCodeStore;

  /** 소셜 로그인 완료 후 리다이렉트할 프론트엔드 URL */
  @Value("${app.oauth2.redirect-uri:http://localhost:3000/auth/callback}")
  private String redirectUri;

  /**
   * 소셜 로그인 성공 시 1회용 코드를 발급하여 프론트엔드로 302 리다이렉트한다.
   *
   * @param webFilterExchange 현재 요청/응답 컨텍스트
   * @param authentication    성공한 인증 객체 (CustomOAuth2User 포함)
   * @return 응답 완료 신호
   */
  @Override
  public Mono<Void> onAuthenticationSuccess(WebFilterExchange webFilterExchange, Authentication authentication) {
    // CustomOAuth2User.getName()이 DB username을 반환한다
    String code = loginCodeStore.issue(authentication.getName());

    URI location = UriComponentsBuilder.fromUriString(redirectUri)
        .queryParam("code", code)
        .build()
        .toUri();
    webFilterExchange.getExchange().getResponse().setStatusCode(HttpStatus.FOUND);
    webFilterExchange.getExchange().getResponse().getHeaders().setLocation(location);
    return webFilterExchange.getExchange().getResponse().setComplete();
  }
}
