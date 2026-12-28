-- Optional manual schema reference (Spring Data JPA ddl-auto=update also maintains these tables automatically)
CREATE DATABASE IF NOT EXISTS inspection_agent
  DEFAULT CHARACTER SET utf8mb4
  COLLATE utf8mb4_unicode_ci;

USE inspection_agent;

CREATE TABLE IF NOT EXISTS llm_model (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  name VARCHAR(100) NOT NULL,
  provider VARCHAR(50) NOT NULL COMMENT 'BUILTIN_RULE / OPENAI_COMPAT / OLLAMA / DEEPSEEK / QWEN',
  base_url VARCHAR(255),
  api_key VARCHAR(255),
  model_name VARCHAR(100) NOT NULL,
  temperature DOUBLE DEFAULT 0.2,
  max_tokens INT DEFAULT 2048,
  timeout_seconds INT DEFAULT 45,
  enabled TINYINT(1) DEFAULT 1,
  is_default TINYINT(1) DEFAULT 0,
  description VARCHAR(500),
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS skill_definition (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  skill_key VARCHAR(80) NOT NULL UNIQUE,
  name VARCHAR(100) NOT NULL,
  category VARCHAR(50) NOT NULL COMMENT 'COMPUTE / MEMORY / STORAGE / NETWORK / PROCESS / SYSTEM / CUSTOM',
  description VARCHAR(500) NOT NULL,
  execution_type VARCHAR(40) NOT NULL COMMENT 'BUILTIN_OSHI / READONLY_SHELL / HTTP_GET',
  config_json TEXT COMMENT 'Thresholds, shell command, or HTTP endpoint config',
  input_schema_json TEXT COMMENT 'JSON Schema for Agent tool calling',
  prompt_hint VARCHAR(500) COMMENT 'Guidance for Agent on when and how to interpret results',
  risk_level VARCHAR(20) DEFAULT 'SAFE' COMMENT 'SAFE / READONLY_CMD / EXTERNAL_HTTP',
  timeout_ms INT DEFAULT 5000,
  enabled TINYINT(1) DEFAULT 1,
  builtin TINYINT(1) DEFAULT 0,
  sort_order INT DEFAULT 10,
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS inspection_report (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  title VARCHAR(200) NOT NULL,
  host_name VARCHAR(120),
  os_info VARCHAR(200),
  trigger_type VARCHAR(40) DEFAULT 'AGENT_CHAT' COMMENT 'ONE_CLICK / AGENT_CHAT / QUICK_CHECK',
  model_used VARCHAR(100),
  health_score INT NOT NULL,
  health_level VARCHAR(20) NOT NULL COMMENT 'HEALTHY / ATTENTION / CRITICAL',
  tldr_summary TEXT NOT NULL COMMENT 'L1 human-readable conclusion',
  findings_json LONGTEXT COMMENT 'L2 prioritized metric cards & plain-language interpretation',
  recommendations_json LONGTEXT COMMENT 'L3 actionable remediation suggestions',
  raw_metrics_json LONGTEXT COMMENT 'Raw collected metrics for collapsible evidence & diff',
  execution_steps_json LONGTEXT COMMENT 'Agent Plan + ReAct step trace',
  markdown_content LONGTEXT COMMENT 'Human-readable Markdown export',
  duration_ms BIGINT DEFAULT 0,
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS chat_message (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  session_id VARCHAR(64) NOT NULL,
  role VARCHAR(20) NOT NULL COMMENT 'user / assistant',
  content LONGTEXT NOT NULL,
  steps_json LONGTEXT,
  report_id BIGINT,
  model_used VARCHAR(100),
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
  INDEX idx_chat_session (session_id, created_at)
);

CREATE TABLE IF NOT EXISTS llm_infer_log (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  request_id VARCHAR(64) NOT NULL,
  session_id VARCHAR(64),
  stage VARCHAR(32) NOT NULL COMMENT 'ROUTE / REACT_PLAN / CHAT / SYNTHESIS / REPORT / TEST',
  model_name VARCHAR(100) NOT NULL,
  provider VARCHAR(40),
  prompt_chars INT DEFAULT 0,
  response_chars INT DEFAULT 0,
  prompt_tokens INT DEFAULT 0,
  completion_tokens INT DEFAULT 0,
  total_tokens INT DEFAULT 0,
  duration_ms BIGINT DEFAULT 0,
  status VARCHAR(20) NOT NULL DEFAULT 'SUCCESS',
  error_msg VARCHAR(500),
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
  INDEX idx_llm_req (request_id, created_at)
);

CREATE TABLE IF NOT EXISTS tool_execute_log (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  request_id VARCHAR(64) NOT NULL,
  session_id VARCHAR(64),
  skill_key VARCHAR(80) NOT NULL,
  skill_name VARCHAR(120),
  execution_type VARCHAR(40),
  command_text VARCHAR(300),
  params_json TEXT,
  status VARCHAR(20) NOT NULL DEFAULT 'SUCCESS' COMMENT 'SUCCESS / BLOCKED / FAIL',
  result_level VARCHAR(20),
  summary VARCHAR(500),
  duration_ms BIGINT DEFAULT 0,
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
  INDEX idx_tool_req (request_id, created_at)
);

CREATE TABLE IF NOT EXISTS scheduled_task (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  name VARCHAR(120) NOT NULL,
  cron_expr VARCHAR(64) NOT NULL,
  model_id BIGINT,
  webhook_url VARCHAR(300),
  enabled TINYINT(1) NOT NULL DEFAULT 1,
  max_retries INT NOT NULL DEFAULT 3,
  last_status VARCHAR(32),
  last_health_level VARCHAR(20),
  last_report_id BIGINT,
  last_summary VARCHAR(500),
  alert_count INT NOT NULL DEFAULT 0,
  run_count INT NOT NULL DEFAULT 0,
  last_run_at DATETIME,
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
);
