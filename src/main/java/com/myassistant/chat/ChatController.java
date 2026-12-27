package com.myassistant.chat;

import com.myassistant.chat.dto.ChatRequest;
import com.myassistant.ratelimit.RateLimiter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

/**
 * AI 채팅 SSE 스트리밍 API 컨트롤러
 * - POST /api/chat/stream (본문: {"message": 질문, "conversationId": 대화 ID}) 으로 대화 · 출처 · 답변 토큰 이벤트 스트림 제공
 * - 질문을 URL이 아닌 본문으로 받아 접속 로그 · 브라우저 기록에 질문 내용이 남지 않게 한다
 */
@RestController
@RequestMapping("/api/chat")
@RequiredArgsConstructor
public class ChatController {

  private final ChatService chatService;
  private final RateLimiter rateLimiter;

  // 질문 최대 길이 (프롬프트 토큰 비용을 고려)
  private static final int MAX_MESSAGE_LENGTH = 2000;

  /**
   * POST /api/chat/stream
   * - SSE(Server-Sent Events) 방식으로 conversation(대화 ID) → sources(출처 목록) → token(답변 토큰) 이벤트를 스트리밍
   * - conversationId를 넘기면 이전 대화 맥락을 이어가고, 생략하면 새 대화를 만든다
   * - 첫 토큰을 빠르게 전달해 체감 응답속도 개선
   *
   * @param request     질문과 이어갈 대화 ID
   * @param userDetails 인증된 사용자 정보
   * @return SSE 이벤트 스트림
   * @throws IllegalArgumentException 질문이 비어있거나 너무 긴 경우 (400)
   * @throws com.myassistant.conversation.ConversationNotFoundException 대화가 없거나 다른 사용자의 대화인 경우 (404)
   * @throws com.myassistant.ratelimit.RateLimitExceededException 사용자별 질문 횟수 한도를 넘은 경우 (429)
   */
  @PostMapping(value = "/stream", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  public Flux<ServerSentEvent<String>> stream(
      @RequestBody ChatRequest request,
      @AuthenticationPrincipal UserDetails userDetails
  ) {
    String message = request.message();
    if (message == null || message.isBlank()) {
      throw new IllegalArgumentException("질문을 입력해주세요.");
    }
    if (message.length() > MAX_MESSAGE_LENGTH) {
      throw new IllegalArgumentException("질문은 " + MAX_MESSAGE_LENGTH + "자 이하로 입력해주세요.");
    }
    // 잘못된 요청(400)은 횟수에서 빼고, OpenAI를 호출하게 될 질문만 센다
    rateLimiter.checkChat(userDetails.getUsername());
    return chatService.streamAnswer(message.strip(), request.conversationId(), userDetails.getUsername());
  }
}
