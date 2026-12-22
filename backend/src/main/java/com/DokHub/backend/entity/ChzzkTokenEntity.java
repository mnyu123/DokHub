package com.DokHub.backend.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 치지직 앱 유지용 토큰. 항상 한 행(id=1)만 사용합니다. */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "chzzk_token", schema = "dokhub")
public class ChzzkTokenEntity {

    @Id
    private Integer id;

    @Column(name = "encrypted_refresh_token", nullable = false, length = 1024)
    private String encryptedRefreshToken;

    @Column(name = "refreshed_at", nullable = false)
    private Long refreshedAt;

    @Column(name = "last_used_at")
    private Long lastUsedAt;
}
