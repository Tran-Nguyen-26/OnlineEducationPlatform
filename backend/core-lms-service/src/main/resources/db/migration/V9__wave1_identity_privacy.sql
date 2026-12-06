-- Wave 1: Identity Verification, Root Admin, Device/Stream Control, Privacy (Law 91/2025) & Subtitles

-- 1. Users: Root Admin flag + email verification + activity/dormant timestamps
ALTER TABLE users ADD COLUMN IF NOT EXISTS is_root_admin boolean NOT NULL DEFAULT false;
ALTER TABLE users ADD COLUMN IF NOT EXISTS email_verified_at timestamptz;
ALTER TABLE users ADD COLUMN IF NOT EXISTS last_login_at timestamptz;
ALTER TABLE users ADD COLUMN IF NOT EXISTS dormant_at timestamptz;

CREATE UNIQUE INDEX IF NOT EXISTS uq_users_single_root_admin
    ON users (is_root_admin) WHERE is_root_admin = true;

-- Backfill existing ACTIVE accounts as verified & promote earliest active ADMIN if no root admin exists yet
UPDATE users SET email_verified_at = created_at
WHERE account_status = 'ACTIVE' AND email_verified_at IS NULL;

UPDATE users SET is_root_admin = true
WHERE id = (
    SELECT id FROM users
    WHERE role = 'ADMIN' AND account_status = 'ACTIVE'
    ORDER BY created_at ASC LIMIT 1
)
AND NOT EXISTS (SELECT 1 FROM users WHERE is_root_admin = true);

-- 2. Email Verification & Dormant Reactivation OTP/Link tokens
CREATE TABLE IF NOT EXISTS email_verification_tokens (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id         uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    purpose         varchar(40) NOT NULL,
    otp_hash        varchar(255) NOT NULL,
    token_hash      varchar(255) NOT NULL UNIQUE,
    expires_at      timestamptz NOT NULL,
    used_at         timestamptz,
    attempt_count   integer NOT NULL DEFAULT 0,
    created_at      timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_evt_user_purpose ON email_verification_tokens (user_id, purpose, created_at DESC);

-- 3. Refresh Tokens: device tracking for 3-device limit & remote sign-out
ALTER TABLE refresh_tokens ADD COLUMN IF NOT EXISTS device_id varchar(128);
ALTER TABLE refresh_tokens ADD COLUMN IF NOT EXISTS last_used_at timestamptz NOT NULL DEFAULT now();
ALTER TABLE refresh_tokens ADD COLUMN IF NOT EXISTS ip_address varchar(64);
ALTER TABLE refresh_tokens ADD COLUMN IF NOT EXISTS access_jti varchar(64);
CREATE INDEX IF NOT EXISTS idx_rt_user_active_device ON refresh_tokens (user_id, is_revoked, last_used_at ASC);

-- 4. Personal Data Privacy Requests (Law 91/2025 & Decree 356/2025)
CREATE TABLE IF NOT EXISTS account_privacy_requests (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id         uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    request_type    varchar(20) NOT NULL,
    status          varchar(20) NOT NULL DEFAULT 'PENDING',
    reason          text,
    requested_at    timestamptz NOT NULL DEFAULT now(),
    processed_by    uuid REFERENCES users(id),
    processed_at    timestamptz,
    admin_note      text,
    version         bigint NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_apr_status_requested ON account_privacy_requests (status, requested_at DESC);
CREATE INDEX IF NOT EXISTS idx_apr_user_id ON account_privacy_requests (user_id, requested_at DESC);

-- 5. Video Heartbeat Telemetry Logs (stream auditing + Dormant 24m purge + Wave 2 server-side %)
CREATE TABLE IF NOT EXISTS video_heartbeat_logs (
    id               uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id          uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    enrollment_id    uuid REFERENCES enrollments(id) ON DELETE CASCADE,
    lesson_id        uuid NOT NULL REFERENCES lessons(id) ON DELETE CASCADE,
    content_id       uuid NOT NULL REFERENCES lesson_contents(id) ON DELETE CASCADE,
    device_id        varchar(128) NOT NULL,
    session_id       varchar(128) NOT NULL,
    position_seconds integer NOT NULL DEFAULT 0,
    delta_seconds    integer NOT NULL DEFAULT 0,
    created_at       timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_vhl_user_created ON video_heartbeat_logs (user_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_vhl_enrollment_lesson ON video_heartbeat_logs (enrollment_id, lesson_id);

-- 6. Lesson Contents: optional .vtt/.srt subtitle storage
ALTER TABLE lesson_contents ADD COLUMN IF NOT EXISTS vtt_storage_key varchar(500);
ALTER TABLE lesson_contents ADD COLUMN IF NOT EXISTS vtt_file_name varchar(255);
