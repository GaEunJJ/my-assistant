package com.myassistant.ratelimit;

/**
 * 요청 종류 하나에 대한 횟수 제한 정책
 *
 * @param action    사용자에게 보여줄 요청 이름 (예: "질문", "문서 업로드")
 * @param perMinute 1분당 최대 횟수 (0이면 분 단위 제한 없음)
 * @param perDay    하루(24시간)당 최대 횟수 (0이면 일 단위 제한 없음)
 */
public record RateLimitPolicy(String action, int perMinute, int perDay) {

  /**
   * 정책 값을 검증한다.
   *
   * @throws IllegalArgumentException 횟수가 음수이거나 두 기간 모두 0인 경우
   */
  public RateLimitPolicy {
    if (perMinute < 0 || perDay < 0) {
      throw new IllegalArgumentException("요청 제한 횟수는 0 이상이어야 합니다: " + action);
    }
    if (perMinute == 0 && perDay == 0) {
      throw new IllegalArgumentException("요청 제한은 1분 또는 하루 중 하나 이상 지정해야 합니다: " + action);
    }
  }

  /**
   * 안내 문구에 넣을 제한 설명을 만든다.
   *
   * @return "1분 10회, 하루 100회" 형태의 설명
   */
  public String describe() {
    if (perMinute == 0) {
      return "하루 " + perDay + "회";
    }
    if (perDay == 0) {
      return "1분 " + perMinute + "회";
    }
    return "1분 " + perMinute + "회, 하루 " + perDay + "회";
  }
}
