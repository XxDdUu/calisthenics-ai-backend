-- Adaptive Recovery & Deload tables.

CREATE TABLE recovery_monitoring_sessions (
    id                      BIGSERIAL PRIMARY KEY,
    user_id                 BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    status                  VARCHAR(20) NOT NULL,
    duration_days           INT         NOT NULL,
    start_date              DATE        NOT NULL,
    end_date                DATE        NOT NULL,
    plan_id                 BIGINT      REFERENCES workout_plans (id) ON DELETE SET NULL,
    baseline_assessment_id  BIGINT,
    final_assessment_id     BIGINT,
    final_action            VARCHAR(30),
    created_at              TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    completed_at            TIMESTAMP WITH TIME ZONE,
    cancelled_at            TIMESTAMP WITH TIME ZONE,
    CONSTRAINT chk_recovery_monitoring_duration CHECK (duration_days BETWEEN 3 AND 5),
    CONSTRAINT chk_recovery_monitoring_status CHECK (status IN ('ACTIVE', 'COMPLETED', 'CANCELLED'))
);

CREATE UNIQUE INDEX uk_recovery_monitoring_one_active_per_user
    ON recovery_monitoring_sessions (user_id) WHERE status = 'ACTIVE';
CREATE INDEX idx_recovery_monitoring_user_created
    ON recovery_monitoring_sessions (user_id, created_at DESC);
CREATE INDEX idx_recovery_monitoring_active_end
    ON recovery_monitoring_sessions (end_date) WHERE status = 'ACTIVE';

CREATE TABLE recovery_assessments (
    id                           BIGSERIAL PRIMARY KEY,
    user_id                      BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    session_id                   BIGINT      REFERENCES recovery_monitoring_sessions (id) ON DELETE SET NULL,
    status                       VARCHAR(30) NOT NULL,
    trend                        VARCHAR(30) NOT NULL,
    confidence                   VARCHAR(10) NOT NULL,
    fatigue_class                VARCHAR(40) NOT NULL,
    observations_json            TEXT,
    recommendation_action        VARCHAR(30) NOT NULL,
    recommendation_duration_days INT,
    requires_confirmation        BOOLEAN     NOT NULL DEFAULT TRUE,
    data_points                  INT         NOT NULL DEFAULT 0,
    source                       VARCHAR(10) NOT NULL DEFAULT 'RULES',
    created_at                   TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_recovery_assessments_user_created ON recovery_assessments (user_id, created_at DESC);
CREATE INDEX idx_recovery_assessments_session ON recovery_assessments (session_id);

ALTER TABLE recovery_monitoring_sessions
    ADD CONSTRAINT fk_recovery_monitoring_baseline FOREIGN KEY (baseline_assessment_id)
        REFERENCES recovery_assessments (id) ON DELETE SET NULL,
    ADD CONSTRAINT fk_recovery_monitoring_final FOREIGN KEY (final_assessment_id)
        REFERENCES recovery_assessments (id) ON DELETE SET NULL;

CREATE TABLE user_recovery_checkins (
    id             BIGSERIAL PRIMARY KEY,
    user_id        BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    checkin_date   DATE        NOT NULL,
    energy         INT,
    fatigue        INT,
    sleep_hours    NUMERIC(3, 1),
    sleep_quality  INT,
    soreness       INT,
    motivation     INT,
    pain_level     INT,
    pain_area      VARCHAR(100),
    notes          TEXT,
    source         VARCHAR(10) NOT NULL DEFAULT 'MANUAL',
    session_id     BIGINT      REFERENCES recovery_monitoring_sessions (id) ON DELETE SET NULL,
    created_at     TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    updated_at     TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_user_recovery_checkin_day UNIQUE (user_id, checkin_date),
    CONSTRAINT chk_recovery_checkin_energy CHECK (energy IS NULL OR energy BETWEEN 1 AND 5),
    CONSTRAINT chk_recovery_checkin_fatigue CHECK (fatigue IS NULL OR fatigue BETWEEN 1 AND 5),
    CONSTRAINT chk_recovery_checkin_sleep_hours CHECK (sleep_hours IS NULL OR (sleep_hours >= 0 AND sleep_hours <= 14)),
    CONSTRAINT chk_recovery_checkin_sleep_quality CHECK (sleep_quality IS NULL OR sleep_quality BETWEEN 1 AND 5),
    CONSTRAINT chk_recovery_checkin_soreness CHECK (soreness IS NULL OR soreness BETWEEN 1 AND 5),
    CONSTRAINT chk_recovery_checkin_motivation CHECK (motivation IS NULL OR motivation BETWEEN 1 AND 5),
    CONSTRAINT chk_recovery_checkin_pain CHECK (pain_level IS NULL OR pain_level BETWEEN 0 AND 10)
);

CREATE INDEX idx_user_recovery_checkins_user_date ON user_recovery_checkins (user_id, checkin_date DESC);

CREATE TABLE training_plan_adjustments (
    id                    BIGSERIAL PRIMARY KEY,
    user_id               BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    source_plan_id        BIGINT      REFERENCES workout_plans (id) ON DELETE SET NULL,
    new_plan_id           BIGINT      REFERENCES workout_plans (id) ON DELETE SET NULL,
    session_id            BIGINT      REFERENCES recovery_monitoring_sessions (id) ON DELETE SET NULL,
    assessment_id         BIGINT      REFERENCES recovery_assessments (id) ON DELETE SET NULL,
    plan_type             VARCHAR(20) NOT NULL DEFAULT 'DELOAD',
    status                VARCHAR(20) NOT NULL,
    duration_days         INT         NOT NULL,
    volume_target_percent INT         NOT NULL,
    intensity             VARCHAR(20) NOT NULL,
    payload_json          TEXT        NOT NULL,
    requires_confirmation BOOLEAN     NOT NULL DEFAULT TRUE,
    created_at            TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    decided_at            TIMESTAMP WITH TIME ZONE,
    expires_at            TIMESTAMP WITH TIME ZONE,
    return_schedule_json  TEXT
);

CREATE INDEX idx_training_plan_adjustments_user_created ON training_plan_adjustments (user_id, created_at DESC);
CREATE INDEX idx_training_plan_adjustments_new_plan ON training_plan_adjustments (new_plan_id);
