output "url" {
  description = "Public HTTPS address (CloudFront)"
  value       = "https://${aws_cloudfront_distribution.site.domain_name}"
}

output "ecr_repositories" {
  description = "Push the six images here (tag = var.image_tag)"
  value       = { for k, r in aws_ecr_repository.svc : k => r.repository_url }
}

output "cdn_key_pair_id" {
  description = "CloudFront Public Key ID used by core-lms-service for PA-A signed media URLs"
  value       = aws_cloudfront_public_key.media.id
}

output "alerts_topic_arn" {
  description = "SNS topic ARN receiving CloudWatch SLO/resource alarms"
  value       = aws_sns_topic.alerts.arn
}

output "cloudwatch_dashboard" {
  description = "CloudWatch Dashboard name"
  value       = aws_cloudwatch_dashboard.oep.dashboard_name
}

output "admin_login" {
  value = "admin@oep.local"
}

output "demo_password" {
  value     = "Demo-${random_password.demo.result}"
  sensitive = true
}

output "admin_password" {
  value     = "Adm1n-${random_password.admin.result}"
  sensitive = true
}
