package com.myassistant.auth;

import com.myassistant.auth.dto.AuthResponse;
import com.myassistant.auth.dto.LoginRequest;
import com.myassistant.auth.dto.OAuth2CodeExchangeRequest;
import com.myassistant.auth.dto.RegisterRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/**
 * 회원가입 / 로그인 API
 * POST /api/auth/register — 회원가입 후 JWT 반환
 * POST /api/auth/login    — 로그인 후 JWT 반환
 * POST /api/auth/oauth2/token — 소셜 로그인 1회용 코드를 JWT로 교환
 */
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

  private final AuthService authService;

  @PostMapping("/register")
  public Mono<ResponseEntity<AuthResponse>> register(@Valid @RequestBody RegisterRequest request) {
    return authService.register(request)
        .map(response -> ResponseEntity.status(HttpStatus.CREATED).body(response));
  }

  @PostMapping("/login")
  public Mono<ResponseEntity<AuthResponse>> login(@Valid @RequestBody LoginRequest request) {
    return authService.login(request)
        .map(ResponseEntity::ok);
  }

  /**
   * POST /api/auth/oauth2/token
   * - 소셜 로그인 성공 리다이렉트(?code=)로 받은 1회용 코드를 JWT로 교환한다
   * - 코드는 한 번만 쓸 수 있고 30초 뒤 만료된다 (토큰을 URL에 노출하지 않기 위한 단계)
   *
   * @param request 1회용 코드
   * @return 200 OK와 발급된 JWT
   * @throws IllegalArgumentException 코드가 없거나, 이미 사용했거나, 만료된 경우 (400)
   */
  @PostMapping("/oauth2/token")
  public Mono<ResponseEntity<AuthResponse>> exchangeOAuth2Code(@Valid @RequestBody OAuth2CodeExchangeRequest request) {
    return authService.exchangeOAuth2Code(request.code())
        .map(ResponseEntity::ok);
  }
}
