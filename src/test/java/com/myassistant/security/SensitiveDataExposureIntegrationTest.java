package com.myassistant.security;

import com.myassistant.oauth2.OAuth2LoginCodeStore;
import com.myassistant.support.IntegrationTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.util.Map;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 민감 정보 노출 방지 통합 테스트
 * - 채팅 질문은 URL이 아닌 POST 본문으로만 받는지 검증한다 (접속 로그 · 브라우저 기록에 질문이 남지 않게)
 * - 소셜 로그인 1회용 코드가 HTTP API로 한 번만 JWT와 교환되는지 검증한다 (URL에 JWT를 노출하지 않게)
 */
@DisplayName("민감 정보 노출 방지")
class SensitiveDataExposureIntegrationTest extends IntegrationTestSupport {

  @Autowired
  private OAuth2LoginCodeStore loginCodeStore;

  @Nested
  @DisplayName("채팅 질문 전송 방식")
  class ChatRequestMethod {

    /**
     * 질문을 POST 본문으로 보내면 답변이 스트리밍되고 대화에 저장된다.
     */
    @Test
    @DisplayName("질문을 POST 본문으로 보내면 답변을 받고 대화에 저장된다")
    void postBodyChatWorks() throws Exception {
      String token = registerAndGetToken(uniqueUsername("sec"));

      Long conversationId = conversationIdOf(chat(token, "본문으로 보낸 질문"));

      assertThat(listMessages(token, conversationId))
          .extracting(message -> message.content())
          .first().isEqualTo("본문으로 보낸 질문");
    }

    /**
     * 예전 방식(GET + 쿼리스트링)은 더 이상 받지 않는다. 서버 오류(500)가 아닌 405로 안내한다.
     */
    @Test
    @DisplayName("질문을 URL(GET 쿼리스트링)로 보내면 405로 거절한다")
    void getWithQueryStringIsRejected() {
      String token = registerAndGetToken(uniqueUsername("sec"));

      webTestClient.get().uri("/api/chat/stream?message={message}", "URL에 담긴 질문")
          .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
          .accept(MediaType.TEXT_EVENT_STREAM)
          .exchange()
          .expectStatus().isEqualTo(405);
    }

    /**
     * 본문이 JSON 형식이 아니면 서버 오류(500)가 아닌 400으로 안내한다.
     */
    @Test
    @DisplayName("본문 JSON 형식이 깨져 있으면 400으로 거절한다")
    void malformedBodyIsRejected() {
      String token = registerAndGetToken(uniqueUsername("sec"));

      webTestClient.post().uri("/api/chat/stream")
          .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
          .contentType(MediaType.APPLICATION_JSON)
          // 실제 프런트와 같은 Accept (오류 본문은 data:{"message":...} 형태의 SSE로 온다)
          .accept(MediaType.TEXT_EVENT_STREAM)
          .bodyValue("{\"message\": ")
          .exchange()
          .expectStatus().isBadRequest()
          .expectBody(String.class)
          .value(body -> assertThat(body).contains("요청 형식이 올바르지 않습니다."));
    }
  }

  @Nested
  @DisplayName("소셜 로그인 코드 교환")
  class OAuth2CodeExchange {

    /**
     * 1회용 코드를 교환해 받은 JWT로 내 API를 호출할 수 있다.
     */
    @Test
    @DisplayName("1회용 코드를 JWT로 교환하면 그 JWT로 API를 호출할 수 있다")
    void exchangedTokenWorks() {
      String username = uniqueUsername("sec");
      registerAndGetToken(username);
      String code = loginCodeStore.issue(username);

      String token = Objects.requireNonNull(
          exchangeCode(code).expectStatus().isOk()
              .expectBody(new ParameterizedTypeReference<Map<String, String>>() {})
              .returnResult().getResponseBody()).get("accessToken");

      assertThat(token).isNotBlank();
      assertThat(listDocuments(token)).isEmpty();
    }

    /**
     * 같은 코드로 두 번째 교환을 시도하면 거절한다. (기록에 남은 코드로 다른 사람이 로그인할 수 없음)
     */
    @Test
    @DisplayName("이미 사용한 코드로는 다시 교환할 수 없다")
    void reusedCodeIsRejected() {
      String username = uniqueUsername("sec");
      registerAndGetToken(username);
      String code = loginCodeStore.issue(username);
      exchangeCode(code).expectStatus().isOk();

      exchangeCode(code)
          .expectStatus().isBadRequest()
          .expectBody(String.class)
          .value(body -> assertThat(body).contains("다시 로그인해주세요"));
    }

    /**
     * 발급하지 않은 코드와 빈 코드는 거절한다.
     */
    @Test
    @DisplayName("발급하지 않은 코드와 빈 코드는 거절한다")
    void unknownOrBlankCodeIsRejected() {
      exchangeCode("forged-code").expectStatus().isBadRequest();
      exchangeCode("").expectStatus().isBadRequest();
    }

    /**
     * 코드 교환 API를 호출한다. (로그인 전 단계라 Authorization 헤더 없이 호출)
     *
     * @param code 1회용 코드
     * @return 응답 스펙
     */
    private WebTestClient.ResponseSpec exchangeCode(String code) {
      return webTestClient.post().uri("/api/auth/oauth2/token")
          .contentType(MediaType.APPLICATION_JSON)
          .bodyValue(Map.of("code", code))
          .exchange();
    }
  }
}
