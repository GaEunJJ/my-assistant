package com.myassistant.oauth2;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.web.server.WebFilterExchange;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.util.UriComponentsBuilder;
import reactor.core.publisher.Mono;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 소셜 로그인 1회용 코드 단위 테스트
 * - 코드 발급 · 1회 사용 · 만료를 가짜 시계로 검증하고, 로그인 성공 리다이렉트 URL에 JWT 대신 코드만 실리는지 확인한다
 */
@DisplayName("소셜 로그인 1회용 코드")
class OAuth2LoginCodeStoreTest {

  private MutableClock clock;
  private OAuth2LoginCodeStore store;

  /**
   * 유효 시간 30초, 시각을 직접 움직일 수 있는 저장소를 만든다.
   */
  @BeforeEach
  void setUp() {
    clock = new MutableClock(Instant.parse("2026-12-27T00:00:00Z"));
    store = new OAuth2LoginCodeStore(Duration.ofSeconds(30), clock);
  }

  /**
   * 발급한 코드로 사용자 ID를 한 번 받을 수 있다.
   */
  @Test
  @DisplayName("발급한 코드는 사용자 ID로 교환된다")
  void issuedCodeCanBeConsumed() {
    String code = store.issue("alice");

    assertThat(store.consume(code)).contains("alice");
  }

  /**
   * 한 번 사용한 코드는 다시 쓸 수 없다. (기록에 남은 코드를 누가 다시 써도 로그인되지 않음)
   */
  @Test
  @DisplayName("한 번 사용한 코드는 다시 쓸 수 없다")
  void codeCanBeUsedOnlyOnce() {
    String code = store.issue("alice");
    store.consume(code);

    assertThat(store.consume(code)).isEmpty();
  }

  /**
   * 유효 시간이 지난 코드는 쓸 수 없다.
   */
  @Test
  @DisplayName("30초가 지난 코드는 만료된다")
  void expiredCodeIsRejected() {
    String code = store.issue("alice");

    clock.advance(Duration.ofSeconds(30));

    assertThat(store.consume(code)).isEmpty();
  }

  /**
   * 유효 시간 안에는 쓸 수 있다.
   */
  @Test
  @DisplayName("유효 시간 안에는 교환할 수 있다")
  void codeWithinTtlIsAccepted() {
    String code = store.issue("alice");

    clock.advance(Duration.ofSeconds(29));

    assertThat(store.consume(code)).contains("alice");
  }

  /**
   * 발급하지 않은 코드나 빈 값은 거절한다.
   */
  @Test
  @DisplayName("발급하지 않은 코드와 빈 값은 거절한다")
  void unknownCodeIsRejected() {
    assertThat(store.consume("not-issued-code")).isEmpty();
    assertThat(store.consume("")).isEmpty();
    assertThat(store.consume(null)).isEmpty();
  }

  /**
   * 코드는 매번 다르고 URL에 그대로 넣을 수 있는 문자만 쓴다. (256비트 난수, base64url)
   */
  @Test
  @DisplayName("코드는 매번 다르고 URL 안전 문자로만 구성된다")
  void codesAreUniqueAndUrlSafe() {
    Set<String> codes = IntStream.range(0, 100)
        .mapToObj(i -> store.issue("alice"))
        .collect(Collectors.toSet());

    assertThat(codes).hasSize(100)
        .allSatisfy(code -> assertThat(code).hasSize(43).matches("[A-Za-z0-9_-]+"));
  }

  /**
   * 로그인 성공 시 리다이렉트 URL에는 JWT가 아닌 1회용 코드만 실리고, 그 코드로 같은 사용자를 확인할 수 있다.
   */
  @Test
  @DisplayName("로그인 성공 리다이렉트 URL에는 JWT 대신 1회용 코드만 실린다")
  void successHandlerRedirectsWithCodeOnly() {
    OAuth2SuccessHandler handler = new OAuth2SuccessHandler(store);
    ReflectionTestUtils.setField(handler, "redirectUri", "http://localhost:3000/auth/callback");
    MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/login/oauth2/code/google"));

    handler.onAuthenticationSuccess(new WebFilterExchange(exchange, ex -> Mono.empty()),
        new TestingAuthenticationToken("alice", null)).block();

    URI location = Objects.requireNonNull(exchange.getResponse().getHeaders().getLocation());
    var params = UriComponentsBuilder.fromUri(location).build().getQueryParams();
    assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.FOUND);
    assertThat(location.toString()).startsWith("http://localhost:3000/auth/callback?code=");
    assertThat(params).containsOnlyKeys("code");
    assertThat(store.consume(params.getFirst("code"))).contains("alice");
  }

  /**
   * 테스트에서 현재 시각을 직접 앞당길 수 있는 시계
   */
  private static class MutableClock extends Clock {

    private Instant now;

    /**
     * 시작 시각으로 시계를 만든다.
     *
     * @param start 시작 시각
     */
    MutableClock(Instant start) {
      this.now = start;
    }

    /**
     * 시계를 지정한 시간만큼 앞당긴다.
     *
     * @param duration 앞당길 시간
     */
    void advance(Duration duration) {
      now = now.plus(duration);
    }

    /**
     * 시간대를 반환한다.
     *
     * @return UTC
     */
    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    /**
     * 시간대 변경은 테스트에서 쓰지 않으므로 같은 시계를 돌려준다.
     *
     * @param zone 시간대
     * @return 이 시계
     */
    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    /**
     * 현재 가짜 시각을 반환한다.
     *
     * @return 현재 시각
     */
    @Override
    public Instant instant() {
      return now;
    }
  }
}
