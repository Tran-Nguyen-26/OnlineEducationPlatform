variable "region" {
  type    = string
  default = "ap-southeast-1"
}

variable "environment" {
  type    = string
  default = "demo"
}

variable "image_tag" {
  description = "Tag of the images pushed to the ECR repositories (see README)"
  type        = string
  default     = "latest"
}

variable "db_instance_class" {
  description = "RDS size. Connection budget = (task replicas) x (primary pool 30 + replica pool 20); db.t4g.micro allows only ~100 connections"
  type        = string
  default     = "db.t4g.small"
}

variable "multi_az" {
  description = "RDS Multi-AZ standby (production-like availability, doubles the DB cost)"
  type        = bool
  default     = false
}

variable "create_read_replica" {
  description = "RDS read replica used by DB_REPLICA_URL (otherwise the primary serves reads too)"
  type        = bool
  default     = false
}

variable "desired_count" {
  description = "Tasks per service (api-gateway and assessment also autoscale up to 4)"
  type        = number
  default     = 1
}

variable "seed_demo_data" {
  description = "Load the sample teachers/students/courses (profile demo)"
  type        = bool
  default     = true
}

variable "bucket_name" {
  type    = string
  default = ""
}

variable "ai_db_instance_class" {
  description = "RDS instance class for the dedicated oep_ai pgvector PostgreSQL 17 database"
  type        = string
  default     = "db.t4g.micro"
}

variable "ai_provider_api_key" {
  description = "Optional LLM/Embedding provider API key stored in Secrets Manager (blank = retrieval-only fallback)"
  type        = string
  default     = ""
  sensitive   = true
}

variable "otlp_endpoint" {
  description = "OpenTelemetry OTLP HTTP traces endpoint (e.g. AWS ADOT collector). Leave empty to keep tracing disabled."
  type        = string
  default     = ""
}

variable "trace_sample_rate" {
  description = "Trace sampling probability (0.0 disables export until otlp_endpoint is configured)"
  type        = string
  default     = "0.0"
}

variable "alert_email" {
  description = "Optional e-mail address subscribed to the CloudWatch Alarms SNS topic"
  type        = string
  default     = ""
}

variable "exam_prewarm_schedules" {
  description = "Scheduled Mass Exam pre-warming windows (schedule expressions in UTC, e.g. at(2026-12-20T01:45:00) 15 minutes before T_start)"
  type = list(object({
    name                = string
    prewarm_schedule    = string
    scale_back_schedule = string
    min_capacity        = number
  }))
  default = []
}
