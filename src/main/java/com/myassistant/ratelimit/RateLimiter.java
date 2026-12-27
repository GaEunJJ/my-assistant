package com.myassistant.ratelimit;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import io.github.bucket4j.TimeMeter;
import io.github.bucket4j.local.LocalBucketBuilder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * 사용자별 요청 횟수 제한기 (Bucket4j 토큰 버킷)
 * - 사용자·요청 종류마다 버킷을 하나씩 두고, 요청 1건마다 토큰 1개를 쓴다. 토큰은 시간이 지나면 다시 채워진다
 * - OpenAI를 호출하는 채팅·업로드에만 적용해 한 사용자가 비용을 몰아 쓰거나 다른 사용자를 느리게 만드는 것을 막는다
 * - 버킷은 서버 메모리에 있으므로 서버 재시작 시 초기화되고, 서버가 여러 대면 각자 센다 (확장 시 Redis 등으로 이전)
 * - tryConsume은 CAS 기반 lock-free 연산이라 WebFlux 이벤트 루프에서 호출해도 블로킹되지 않는다
 */
@Component
public class RateLimiter {

  private final RateLimitPolicy chatPolicy;
  private final RateLimitPolicy uploadPolicy;
  private final TimeMeter timeMeter;

  // key: "요청종류:userId" — 멀티테넌트 기준과 같게 user_id로 나눈다
  private final Map<String, Bucket> buckets = new ConcurrentHashMap<>();

  /**
   * application.yml의 app.rate-limit 설정으로 제한기를 만든다.
   *
   * @param chatPerMinute   질문 1분당 최대 횟수
   * @param chatPerDay      질문 하루당 최대 횟수
   * @param uploadPerMinute 업로드 1분당 최대 횟수
   * @param uploadPerDay    업로드 하루당 최대 횟수
   */
  @Autowired
  public RateLimiter(
      @Value("${app.rate-limit.chat.per-minute:10}") int chatPerMinute,
      @Value("${app.rate-limit.chat.per-day:100}") int chatPerDay,
      @Value("${app.rate-limit.upload.per-minute:0}") int uploadPerMinute,
      @Value("${app.rate-limit.upload.per-day:20}") int uploadPerDay
  ) {
    this(new RateLimitPolicy("질문", chatPerMinute, chatPerDay),
        new RateLimitPolicy("문서 업로드", uploadPerMinute, uploadPerDay),
        TimeMeter.SYSTEM_MILLISECONDS);
  }

  /**
   * 정책과 시간 측정기를 직접 지정해 제한기를 만든다. (단위 테스트에서 가짜 시계로 시간 경과를 검증할 때 사용)
   *
   * @param chatPolicy   질문 제한 정책
   * @param uploadPolicy 업로드 제한 정책
   * @param timeMeter    버킷이 사용할 시간 측정기
   */
  public RateLimiter(RateLimitPolicy chatPolicy, RateLimitPolicy uploadPolicy, TimeMeter timeMeter) {
    this.chatPolicy = chatPolicy;
    this.uploadPolicy = uploadPolicy;
    this.timeMeter = timeMeter;
  }

  /**
   * 질문 1건을 허용할지 확인하고, 허용하면 남은 횟수를 1 줄인다.
   *
   * @param userId 현재 사용자 ID
   * @throws RateLimitExceededException 질문 횟수 한도를 넘은 경우
   */
  public void checkChat(String userId) {
    consume("chat", userId, chatPolicy);
  }

  /**
   * 문서 업로드 1건을 허용할지 확인하고, 허용하면 남은 횟수를 1 줄인다.
   *
   * @param userId 현재 사용자 ID
   * @throws RateLimitExceededException 업로드 횟수 한도를 넘은 경우
   */
  public void checkUpload(String userId) {
    consume("upload", userId, uploadPolicy);
  }

  /**
   * 사용자 버킷에서 토큰 1개를 꺼낸다. 토큰이 없으면 다시 채워질 때까지의 시간을 담아 예외를 던진다.
   *
   * @param type   요청 종류 (버킷 key 구분용)
   * @param userId 현재 사용자 ID
   * @param policy 적용할 제한 정책
   * @throws RateLimitExceededException 한도를 넘은 경우
   */
  private void consume(String type, String userId, RateLimitPolicy policy) {
    Bucket bucket = buckets.computeIfAbsent(type + ":" + userId, key -> newBucket(policy));
    ConsumptionProbe probe = bucket.tryConsumeAndReturnRemaining(1);
    if (probe.isConsumed()) {
      return;
    }
    // 나노초를 초로 올림 (0.3초 남았으면 1초로 안내)
    long retryAfterSeconds = Math.max(1, TimeUnit.NANOSECONDS.toSeconds(probe.getNanosToWaitForRefill() + 999_999_999L));
    throw new RateLimitExceededException(
        policy.action() + " 횟수 한도(" + policy.describe() + ")를 넘었습니다. "
            + formatWait(retryAfterSeconds) + " 후 다시 시도해주세요.",
        retryAfterSeconds);
  }

  /**
   * 정책에 맞는 버킷을 만든다.
   * - 1분 제한: 토큰을 조금씩 계속 채움(greedy) → 6초마다 1회씩 회복되어 대기 시간이 짧다
   * - 하루 제한: 24시간 간격으로 한 번에 채움(intervally) → 하루 한도를 정확히 지킨다
   *
   * @param policy 제한 정책
   * @return 새 버킷
   */
  private Bucket newBucket(RateLimitPolicy policy) {
    LocalBucketBuilder builder = Bucket.builder().withCustomTimePrecision(timeMeter);
    if (policy.perMinute() > 0) {
      builder.addLimit(Bandwidth.builder()
          .capacity(policy.perMinute())
          .refillGreedy(policy.perMinute(), Duration.ofMinutes(1))
          .build());
    }
    if (policy.perDay() > 0) {
      builder.addLimit(Bandwidth.builder()
          .capacity(policy.perDay())
          .refillIntervally(policy.perDay(), Duration.ofDays(1))
          .build());
    }
    return builder.build();
  }

  /**
   * 대기 시간을 사람이 읽기 쉬운 단위로 바꾼다.
   *
   * @param seconds 대기 시간(초)
   * @return "30초", "5분", "3시간" 형태의 문자열
   */
  private String formatWait(long seconds) {
    if (seconds < 60) {
      return seconds + "초";
    }
    if (seconds < 3600) {
      return (seconds + 59) / 60 + "분";
    }
    return (seconds + 3599) / 3600 + "시간";
  }
}
