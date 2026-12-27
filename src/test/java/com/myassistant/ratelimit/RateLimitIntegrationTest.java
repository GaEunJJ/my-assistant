package com.myassistant.ratelimit;

import com.myassistant.support.IntegrationTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 요청 횟수 제한 통합 테스트
 * - 실제 HTTP 요청으로 기본 설정(질문 1분 10회)을 넘기면 429와 안내 메시지·Retry-After 헤더가 오는지 검증한다
 */
@DisplayName("요청 횟수 제한")
class RateLimitIntegrationTest extends IntegrationTestSupport {

  private static final int CHAT_PER_MINUTE = 10;

  /**
   * 1분에 10번 질문한 뒤 11번째 질문은 429로 거절되고, LLM은 호출되지 않는다.
   */
  @Test
  @DisplayName("1분 질문 한도를 넘으면 429와 안내 메시지를 받고 LLM은 호출되지 않는다")
  void chatOverLimitReturns429() {
    String token = registerAndGetToken(uniqueUsername("rate"));
    uploadAndAwaitIndexed(token, "rules.txt", "휴가 규정 연차 15일");

    IntStream.range(0, CHAT_PER_MINUTE).forEach(i -> chat(token, "휴가 규정 알려줘 " + i));
    int promptsBefore = chatModel.recordedPromptTexts().size();

    chatRequest(token, "휴가 규정 알려줘", null)
        .expectStatus().isEqualTo(429)
        .expectHeader().exists(HttpHeaders.RETRY_AFTER)
        .expectBody(String.class)
        .value(body -> assertThat(body).contains("질문 횟수 한도(1분 10회, 하루 100회)"));

    assertThat(chatModel.recordedPromptTexts()).hasSize(promptsBefore);
  }

  /**
   * 한 사용자가 한도를 넘겨도 다른 사용자는 정상적으로 질문할 수 있다.
   */
  @Test
  @DisplayName("다른 사용자는 영향을 받지 않는다")
  void otherUserIsNotAffected() {
    String heavyUser = registerAndGetToken(uniqueUsername("rate"));
    String otherUser = registerAndGetToken(uniqueUsername("rate"));

    IntStream.range(0, CHAT_PER_MINUTE).forEach(i -> chat(heavyUser, "질문 " + i));
    chatRequest(heavyUser, "한도 초과 질문", null).expectStatus().isEqualTo(429);

    chatRequest(otherUser, "다른 사용자의 질문", null).expectStatus().isOk();
  }

  /**
   * 빈 질문처럼 잘못된 요청(400)은 횟수에 포함되지 않는다.
   */
  @Test
  @DisplayName("잘못된 요청(400)은 횟수에 세지 않는다")
  void badRequestIsNotCounted() {
    String token = registerAndGetToken(uniqueUsername("rate"));

    IntStream.range(0, CHAT_PER_MINUTE).forEach(i -> chatRequest(token, " ", null).expectStatus().isBadRequest());

    chatRequest(token, "정상 질문", null).expectStatus().isOk();
  }
}
