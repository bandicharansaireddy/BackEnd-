ALTER TABLE users ADD COLUMN username VARCHAR(40) NULL,
  ADD COLUMN updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  MODIFY COLUMN mobile VARCHAR(10) NULL;

UPDATE users SET username = CONCAT('legacy-', id) WHERE username IS NULL;

ALTER TABLE users MODIFY COLUMN username VARCHAR(40) NOT NULL,
  ADD CONSTRAINT uk_users_username UNIQUE (username);

CREATE TABLE tokens (
  id VARCHAR(36) NOT NULL PRIMARY KEY,
  refresh_session_id VARCHAR(36) NOT NULL UNIQUE,
  user_id BIGINT NOT NULL,
  expires_at TIMESTAMP NOT NULL,
  CONSTRAINT fk_tokens_refresh FOREIGN KEY (refresh_session_id) REFERENCES refresh_sessions(id),
  CONSTRAINT fk_tokens_user FOREIGN KEY (user_id) REFERENCES users(id),
  INDEX idx_tokens_user (user_id)
);

