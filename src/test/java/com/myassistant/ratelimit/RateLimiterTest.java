package com.myassistant.ratelimit;

import io.github.bucket4j.TimeMeter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 사용자별 요청 횟수 제한기 단위 테스트
 * - 실제로 1분·하루를 기다리지 않도록 가짜 시계(FakeTimeMeter)로 시간을 앞당겨 회복 동작을 검증한다
 */
@DisplayName("요청 횟수 제한기")
class RateLimiterTest {

  private FakeTimeMeter clock;
  private RateLimiter rateLimiter;

  /**
   * 질문 1분 3회·하루 5회, 업로드 하루 2회로 작게 설정한 제한기를 만든다.
   */
  @BeforeEach
  void setUp() {
    clock = new FakeTimeMeter();
    rateLimiter = new RateLimiter(
        new RateLimitPolicy("질문", 3, 5),
        new RateLimitPolicy("문서 업로드", 0, 2),
        clock);
  }

  /**
   * 1분 한도까지는 허용하고, 넘으면 대기 시간을 담은 예외를 던진다.
   */
  @Test
  @DisplayName("1분 한도를 넘으면 429용 예외와 재시도 시간을 알려준다")
  void exceedsPerMinuteLimit() {
    IntStream.range(0, 3).forEach(i -> rateLimiter.checkChat("alice"));

    assertThatThrownBy(() -> rateLimiter.checkChat("alice"))
        .isInstanceOf(RateLimitExceededException.class)
        .hasMessageContaining("질문 횟수 한도(1분 3회, 하루 5회)")
        .satisfies(e -> assertThat(((RateLimitExceededException) e).getRetryAfterSeconds())
            .isBetween(1L, 60L));
  }

  /**
   * 1분 한도는 시간이 지나면 조금씩 회복된다. (1분 3회 → 20초마다 1회)
   */
  @Test
  @DisplayName("시간이 지나면 1분 한도가 회복된다")
  void perMinuteLimitRefills() {
    IntStream.range(0, 3).forEach(i -> rateLimiter.checkChat("alice"));

    clock.advance(Duration.ofSeconds(20));

    assertThatCode(() -> rateLimiter.checkChat("alice")).doesNotThrowAnyException();
    assertThatThrownBy(() -> rateLimiter.checkChat("alice")).isInstanceOf(RateLimitExceededException.class);
  }

  /**
   * 1분 한도가 회복되어도 하루 한도를 다 쓰면 다음 날까지 막는다.
   */
  @Test
  @DisplayName("하루 한도를 다 쓰면 1분이 지나도 다음 날까지 막는다")
  void perDayLimitBlocksUntilNextDay() {
    IntStream.range(0, 3).forEach(i -> rateLimiter.checkChat("alice"));
    clock.advance(Duration.ofMinutes(1));
    IntStream.range(0, 2).forEach(i -> rateLimiter.checkChat("alice"));
    clock.advance(Duration.ofMinutes(1));

    assertThatThrownBy(() -> rateLimiter.checkChat("alice"))
        .isInstanceOf(RateLimitExceededException.class)
        .hasMessageContaining("시간 후 다시 시도해주세요");

    clock.advance(Duration.ofDays(1));
    assertThatCode(() -> rateLimiter.checkChat("alice")).doesNotThrowAnyException();
  }

  /**
   * 한 사용자가 한도를 다 써도 다른 사용자는 영향을 받지 않는다. (user_id별 버킷)
   */
  @Test
  @DisplayName("사용자마다 따로 센다")
  void limitsArePerUser() {
    IntStream.range(0, 3).forEach(i -> rateLimiter.checkChat("alice"));

    assertThatThrownBy(() -> rateLimiter.checkChat("alice")).isInstanceOf(RateLimitExceededException.class);
    assertThatCode(() -> rateLimiter.checkChat("bob")).doesNotThrowAnyException();
  }

  /**
   * 질문과 업로드는 서로 다른 버킷이라 한쪽을 다 써도 다른 쪽은 쓸 수 있다.
   */
  @Test
  @DisplayName("질문과 업로드 한도는 따로 센다")
  void chatAndUploadAreSeparate() {
    IntStream.range(0, 2).forEach(i -> rateLimiter.checkUpload("alice"));

    assertThatThrownBy(() -> rateLimiter.checkUpload("alice"))
        .isInstanceOf(RateLimitExceededException.class)
        .hasMessageContaining("문서 업로드 횟수 한도(하루 2회)");
    assertThatCode(() -> rateLimiter.checkChat("alice")).doesNotThrowAnyException();
  }

  /**
   * 1분·하루 모두 0인 정책은 설정 실수이므로 생성 시점에 거부한다.
   */
  @Test
  @DisplayName("제한 기간이 하나도 없는 정책은 만들 수 없다")
  void rejectsPolicyWithoutAnyLimit() {
    assertThatThrownBy(() -> new RateLimitPolicy("질문", 0, 0))
        .isInstanceOf(IllegalArgumentException.class);
  }

  /**
   * 테스트에서 시간을 직접 앞당길 수 있는 가짜 시계
   */
  private static class FakeTimeMeter implements TimeMeter {

    private long nanos;

    /**
     * 시계를 지정한 시간만큼 앞당긴다.
     *
     * @param duration 앞당길 시간
     */
    void advance(Duration duration) {
      nanos += duration.toNanos();
    }

    /**
     * 현재 가짜 시각을 나노초로 반환한다.
     *
     * @return 누적된 나노초
     */
    @Override
    public long currentTimeNanos() {
      return nanos;
    }

    /**
     * 실제 벽시계 기반 시간이 아님을 알린다.
     *
     * @return 항상 false
     */
    @Override
    public boolean isWallClockBased() {
      return false;
    }
  }
}
