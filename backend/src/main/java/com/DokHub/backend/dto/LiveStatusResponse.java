package com.DokHub.backend.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/** 방송이 꺼져 있거나 치지직이 값을 주지 않은 항목은 응답에서 제외합니다. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record LiveStatusResponse(
        String livestatus,
        String title,
        String category,
        Integer viewerCount,
        String startedAt,
        Integer followerCount) {
}
