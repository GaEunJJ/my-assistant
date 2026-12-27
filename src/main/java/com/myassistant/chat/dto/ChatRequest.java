package com.myassistant.chat.dto;

/**
 * 채팅 질문 요청 본문
 * - 질문을 URL 쿼리스트링 대신 본문으로 받아 서버·프록시 접속 로그와 브라우저 기록에 질문 내용이 남지 않게 한다
 *
 * @param message        사용자 질문
 * @param conversationId 이어갈 대화 ID (null이면 새 대화)
 */
public record ChatRequest(String message, Long conversationId) {
}
