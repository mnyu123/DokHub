CREATE TABLE IF NOT EXISTS chzzk_token (
    id INT NOT NULL,
    encrypted_refresh_token VARCHAR(1024) NOT NULL,
    refreshed_at BIGINT NOT NULL,
    last_used_at BIGINT DEFAULT NULL,
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
