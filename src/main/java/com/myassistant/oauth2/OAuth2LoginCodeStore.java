package com.myassistant.oauth2;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 소셜 로그인 1회용 코드 저장소
 * - 로그인 성공 시 JWT를 URL에 바로 싣지 않고, 짧은 시간만 유효한 1회용 코드를 발급해 리다이렉트 URL에 싣는다
 * - 프런트는 이 코드를 POST 본문으로 보내 JWT와 교환한다 (OAuth Authorization Code 방식과 같은 원리)
 * - 코드가 방문 기록 · 접속 로그에 남아도 이미 사용했거나 만료되어 재사용할 수 없다
 * - 서버 메모리에 보관하므로 서버가 여러 대면 교환 요청이 발급한 서버로 가야 한다 (확장 시 Redis 등으로 이전)
 */
@Component
public class OAuth2LoginCodeStore {

  // 256비트 난수 → 추측으로 다른 사람의 코드를 맞히는 것이 사실상 불가능
  private static final int CODE_BYTES = 32;

  private final SecureRandom secureRandom = new SecureRandom();
  private final Map<String, PendingLogin> codes = new ConcurrentHashMap<>();
  private final Duration ttl;
  private final Clock clock;

  /**
   * 설정된 유효 시간으로 저장소를 만든다.
   *
   * @param ttl 코드 유효 시간 (기본 30초 — 리다이렉트 직후 바로 교환하므로 짧게 둔다)
   */
  @Autowired
  public OAuth2LoginCodeStore(@Value("${app.oauth2.login-code-ttl:30s}") Duration ttl) {
    this(ttl, Clock.systemUTC());
  }

  /**
   * 유효 시간과 시계를 직접 지정해 저장소를 만든다. (단위 테스트에서 만료를 검증할 때 사용)
   *
   * @param ttl   코드 유효 시간
   * @param clock 현재 시각 기준 시계
   */
  public OAuth2LoginCodeStore(Duration ttl, Clock clock) {
    this.ttl = ttl;
    this.clock = clock;
  }

  /**
   * 사용자에게 1회용 로그인 코드를 발급한다. 발급할 때마다 만료된 코드를 정리해 메모리가 쌓이지 않게 한다.
   *
   * @param username 로그인한 사용자 ID
   * @return URL에 넣을 수 있는 1회용 코드 (base64url, 43자)
   */
  public String issue(String username) {
    Instant now = clock.instant();
    codes.values().removeIf(pending -> pending.isExpired(now));

    byte[] bytes = new byte[CODE_BYTES];
    secureRandom.nextBytes(bytes);
    String code = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    codes.put(code, new PendingLogin(username, now.plus(ttl)));
    return code;
  }

  /**
   * 코드를 사용 처리하고 사용자 ID를 돌려준다. 한 번 사용한 코드는 즉시 삭제되어 다시 쓸 수 없다.
   *
   * @param code 발급받은 1회용 코드
   * @return 유효한 코드면 사용자 ID, 없거나 이미 사용했거나 만료됐으면 빈 값
   */
  public Optional<String> consume(String code) {
    if (code == null || code.isBlank()) {
      return Optional.empty();
    }
    // remove는 원자적이라 같은 코드로 동시에 두 번 요청해도 한 번만 성공한다
    PendingLogin pending = codes.remove(code);
    if (pending == null || pending.isExpired(clock.instant())) {
      return Optional.empty();
    }
    return Optional.of(pending.username());
  }

  /**
   * 교환을 기다리는 로그인 정보
   *
   * @param username  사용자 ID
   * @param expiresAt 만료 시각
   */
  private record PendingLogin(String username, Instant expiresAt) {

    /**
     * 주어진 시각 기준으로 만료되었는지 확인한다.
     *
     * @param now 현재 시각
     * @return 만료되었으면 true
     */
    boolean isExpired(Instant now) {
      return !now.isBefore(expiresAt);
    }
  }
}
