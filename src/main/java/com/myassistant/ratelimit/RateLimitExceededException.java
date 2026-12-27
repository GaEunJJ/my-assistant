package com.myassistant.ratelimit;

import lombok.Getter;

/**
 * 사용자별 요청 횟수 한도를 넘었을 때 발생하는 예외 (429 Too Many Requests)
 */
@Getter
public class RateLimitExceededException extends RuntimeException {

  /** 다시 요청할 수 있을 때까지 남은 시간(초), Retry-After 헤더 값으로 사용 */
  private final long retryAfterSeconds;

  /**
   * 안내 메시지와 재시도 대기 시간으로 예외를 생성한다.
   *
   * @param message           사용자에게 보여줄 안내 메시지
   * @param retryAfterSeconds 다시 요청할 수 있을 때까지 남은 시간(초)
   */
  public RateLimitExceededException(String message, long retryAfterSeconds) {
    super(message);
    this.retryAfterSeconds = retryAfterSeconds;
  }
}
