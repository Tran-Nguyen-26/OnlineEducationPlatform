locals {
  rds_url         = "jdbc:postgresql://${aws_db_instance.primary.address}:5432/oep?sslmode=require&connectTimeout=3"
  rds_replica_url = "jdbc:postgresql://${var.create_read_replica ? aws_db_instance.replica[0].address : aws_db_instance.primary.address}:5432/oep?sslmode=require&connectTimeout=3"
  rabbit_host     = replace(replace(aws_mq_broker.rabbit.instances[0].endpoints[0], "amqps://", ""), ":5671", "")
  public_origin   = "https://${aws_cloudfront_distribution.site.domain_name}"
  s3_origin       = "https://${aws_s3_bucket.content.bucket}.s3.${var.region}.amazonaws.com"
  secret_arn      = aws_secretsmanager_secret.app.arn

  ecr_repos = toset([
    "core-lms-service",
    "assessment-service",
    "worker-service",
    "api-gateway",
    "frontend",
    "ai-tutor",
  ])

  base_env = merge({
    SPRING_PROFILES_ACTIVE = "prod"
    AWS_REGION             = var.region
    TRACE_SAMPLE_RATE      = var.trace_sample_rate
    }, var.otlp_endpoint != "" ? {
    OTLP_ENDPOINT = var.otlp_endpoint
  } : {})
  db_env = {
    DB_URL          = local.rds_url
    DB_USER         = "oep"
    DB_REPLICA_URL  = local.rds_replica_url
    DB_REPLICA_USER = "oep"
  }
  rabbit_env = {
    RABBIT_HOST = local.rabbit_host
    RABBIT_PORT = "5671"
    RABBIT_USER = "oep"
    RABBIT_SSL  = "true"
  }
  storage_env = {
    STORAGE_BUCKET = aws_s3_bucket.content.bucket
  }
  ai_env = merge({
    VECTOR_STORE                 = "pgvector"
    AI_TUTOR_M2_BASE_URL         = "http://core-lms-service.${local.name}.local:8081"
    AI_TUTOR_STORAGE_ORIGIN      = local.s3_origin
    AI_TUTOR_EMBEDDING_SPACE_KEY = "gemini:gemini-embedding-001:768"
    AI_TUTOR_EMBEDDING_PROVIDER  = "gemini"
    AI_TUTOR_EMBEDDING_MODEL     = "gemini-embedding-001"
    AI_TUTOR_EMBEDDING_DIMENSION = "768"
    AI_TUTOR_GENERATION_PROVIDER = "gemini"
    AI_TUTOR_GENERATION_MODEL    = "gemini-2.5-flash"
    AI_TUTOR_DAILY_BUDGET_USD    = "10.0"
    }, var.otlp_endpoint != "" ? {
    OTLP_ENDPOINT = var.otlp_endpoint
  } : {})
  sm = {
    for k in [
      "db_password",
      "ai_db_password",
      "ai_database_url",
      "ai_rabbitmq_url",
      "ai_tutor_service_jwt_secret",
      "ai_provider_api_key",
      "rabbit_password",
      "redis_password",
      "admin_password",
      "demo_password",
      "jwt_private_key",
      "cdn_private_key_b64",
    ] : k => "${local.secret_arn}:${k}::"
  }

  ai_secrets = {
    AI_TUTOR_DATABASE_URL       = local.sm.ai_database_url
    AI_TUTOR_RABBITMQ_URL       = local.sm.ai_rabbitmq_url
    AI_TUTOR_SERVICE_JWT_SECRET = local.sm.ai_tutor_service_jwt_secret
    GEMINI_API_KEY              = local.sm.ai_provider_api_key
  }

  services = {
    core-lms-service = {
      repo            = "core-lms-service"
      port            = 8081
      cpu             = 1024
      memory          = 2048
      autoscale       = true
      exam_prewarm    = true
      command         = null
      healthcheck_cmd = ["CMD-SHELL", "curl -fs http://127.0.0.1:9090/actuator/health/readiness | grep -q UP"]
      env = merge(local.base_env, local.db_env, local.rabbit_env, local.storage_env, {
        REDIS_HOST             = aws_elasticache_replication_group.redis.primary_endpoint_address
        REDIS_SSL              = "true"
        ADMIN_SEED_EMAIL       = "admin@oep.local"
        FRONTEND_BASE_URL      = local.public_origin
        SPRING_PROFILES_ACTIVE = var.seed_demo_data ? "prod,demo" : "prod"
        STORAGE_CORS_ORIGINS   = local.public_origin
        CDN_BASE_URL           = local.public_origin
        CDN_KEY_PAIR_ID        = aws_cloudfront_public_key.media.id
        AI_TUTOR_ENABLED       = "true"
        AI_TUTOR_BASE_URL      = "http://ai-tutor-api.${local.name}.local:8000"
      })
      secrets = {
        DB_PASSWORD                 = local.sm.db_password
        DB_REPLICA_PASSWORD         = local.sm.db_password
        RABBIT_PASSWORD             = local.sm.rabbit_password
        REDIS_PASSWORD              = local.sm.redis_password
        ADMIN_SEED_PASSWORD         = local.sm.admin_password
        OEP_DEMO_PASSWORD           = local.sm.demo_password
        JWT_PRIVATE_KEY_PEM         = local.sm.jwt_private_key
        CDN_PRIVATE_KEY_B64         = local.sm.cdn_private_key_b64
        AI_TUTOR_SERVICE_JWT_SECRET = local.sm.ai_tutor_service_jwt_secret
      }
    }
    assessment-service = {
      repo            = "assessment-service"
      port            = 8082
      cpu             = 512
      memory          = 1024
      autoscale       = true
      exam_prewarm    = true
      command         = null
      healthcheck_cmd = ["CMD-SHELL", "curl -fs http://127.0.0.1:9090/actuator/health/readiness | grep -q UP"]
      env = merge(local.base_env, local.db_env, local.rabbit_env, local.storage_env, {
        JWK_SET_URI = "http://core-lms-service.${local.name}.local:8081/.well-known/jwks.json"
        REDIS_HOST  = aws_elasticache_replication_group.redis.primary_endpoint_address
        REDIS_SSL   = "true"
      })
      secrets = {
        DB_PASSWORD         = local.sm.db_password
        DB_REPLICA_PASSWORD = local.sm.db_password
        RABBIT_PASSWORD     = local.sm.rabbit_password
        REDIS_PASSWORD      = local.sm.redis_password
      }
    }
    worker-service = {
      repo            = "worker-service"
      port            = 8083
      cpu             = 1024
      memory          = 2048
      autoscale       = false
      exam_prewarm    = false
      command         = null
      healthcheck_cmd = ["CMD-SHELL", "curl -fs http://127.0.0.1:9090/actuator/health/readiness | grep -q UP"]
      env = merge(local.base_env, local.db_env, local.rabbit_env, local.storage_env, {
        REDIS_HOST        = aws_elasticache_replication_group.redis.primary_endpoint_address
        REDIS_SSL         = "true"
        JAVA_TOOL_OPTIONS = "-XX:MaxRAMPercentage=40 -XX:+ExitOnOutOfMemoryError -Dsun.net.inetaddr.ttl=10"
      })
      secrets = {
        DB_PASSWORD     = local.sm.db_password
        RABBIT_PASSWORD = local.sm.rabbit_password
        REDIS_PASSWORD  = local.sm.redis_password
      }
    }
    api-gateway = {
      repo            = "api-gateway"
      port            = 8080
      cpu             = 512
      memory          = 1024
      autoscale       = true
      exam_prewarm    = true
      command         = null
      healthcheck_cmd = ["CMD-SHELL", "curl -fs http://127.0.0.1:9090/actuator/health/readiness | grep -q UP"]
      env = merge(local.base_env, {
        CORE_LMS_URL         = "http://core-lms-service.${local.name}.local:8081"
        ASSESSMENT_URL       = "http://assessment-service.${local.name}.local:8082"
        JWK_SET_URI          = "http://core-lms-service.${local.name}.local:8081/.well-known/jwks.json"
        REDIS_HOST           = aws_elasticache_replication_group.redis.primary_endpoint_address
        REDIS_SSL            = "true"
        CORS_ALLOWED_ORIGINS = local.public_origin
        TRUSTED_PROXY_HOPS   = "3" # CloudFront -> ALB -> nginx
      })
      secrets = { REDIS_PASSWORD = local.sm.redis_password }
    }
    frontend = {
      repo            = "frontend"
      port            = 80
      cpu             = 256
      memory          = 512
      autoscale       = false
      exam_prewarm    = false
      command         = null
      healthcheck_cmd = ["CMD-SHELL", "wget -q -O /dev/null http://127.0.0.1/healthz"]
      env = {
        GATEWAY_URL           = "http://api-gateway.${local.name}.local:8080"
        STORAGE_PUBLIC_ORIGIN = local.s3_origin
      }
      secrets = {}
    }
    ai-tutor-api = {
      repo            = "ai-tutor"
      port            = 8000
      cpu             = 512
      memory          = 1024
      autoscale       = true
      exam_prewarm    = false
      command         = ["sh", "-c", "python -m oep_ai_tutor.migrate && exec uvicorn oep_ai_tutor.app:create_app --factory --host 0.0.0.0 --port 8000"]
      healthcheck_cmd = ["CMD", "python", "-c", "import urllib.request; urllib.request.urlopen('http://127.0.0.1:8000/readyz', timeout=3)"]
      env             = local.ai_env
      secrets         = local.ai_secrets
    }
    ai-index-consumer = {
      repo            = "ai-tutor"
      port            = null
      cpu             = 256
      memory          = 512
      autoscale       = false
      exam_prewarm    = false
      command         = ["python", "-m", "oep_ai_tutor.indexing.consumer"]
      healthcheck_cmd = null
      env             = local.ai_env
      secrets         = local.ai_secrets
    }
    ai-index-worker = {
      repo            = "ai-tutor"
      port            = null
      cpu             = 512
      memory          = 1024
      autoscale       = false
      exam_prewarm    = false
      command         = ["python", "-m", "oep_ai_tutor.indexing.worker"]
      healthcheck_cmd = null
      env             = local.ai_env
      secrets         = local.ai_secrets
    }
  }

  exam_prewarm_targets = {
    for pair in flatten([
      for svc_name, svc in local.services : [
        for sched in var.exam_prewarm_schedules : {
          key                 = "${svc_name}-${sched.name}"
          service             = svc_name
          name                = sched.name
          prewarm_schedule    = sched.prewarm_schedule
          scale_back_schedule = sched.scale_back_schedule
          min_capacity        = sched.min_capacity
        }
      ] if svc.exam_prewarm
    ]) : pair.key => pair
  }
}

# ------------------------------------------------------------------ images
resource "aws_ecr_repository" "svc" {
  for_each             = local.ecr_repos
  name                 = "oep/${each.key}"
  image_tag_mutability = "MUTABLE"
  force_delete         = true
  image_scanning_configuration {
    scan_on_push = true
  }
}

resource "aws_ecr_lifecycle_policy" "svc" {
  for_each   = local.ecr_repos
  repository = aws_ecr_repository.svc[each.key].name
  policy = jsonencode({
    rules = [{
      rulePriority = 1, description = "keep the last 10 images"
      selection    = { tagStatus = "any", countType = "imageCountMoreThan", countNumber = 10 }
      action       = { type = "expire" }
    }]
  })
}

# ------------------------------------------------------------------ IAM
data "aws_iam_policy_document" "ecs_assume" {
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["ecs-tasks.amazonaws.com"]
    }
  }
}

resource "aws_iam_role" "execution" {
  name               = "${local.name}-ecs-execution"
  assume_role_policy = data.aws_iam_policy_document.ecs_assume.json
}

resource "aws_iam_role_policy_attachment" "execution" {
  role       = aws_iam_role.execution.name
  policy_arn = "arn:aws:iam::aws:policy/service-role/AmazonECSTaskExecutionRolePolicy"
}

resource "aws_iam_role_policy" "execution_secrets" {
  role = aws_iam_role.execution.id
  name = "read-app-secret"
  policy = jsonencode({
    Version   = "2012-10-17"
    Statement = [{ Effect = "Allow", Action = ["secretsmanager:GetSecretValue"], Resource = local.secret_arn }]
  })
}

resource "aws_iam_role" "task" {
  name               = "${local.name}-ecs-task"
  assume_role_policy = data.aws_iam_policy_document.ecs_assume.json
}

resource "aws_iam_role_policy" "task_s3" {
  role = aws_iam_role.task.id
  name = "content-bucket"
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      { Effect = "Allow", Action = ["s3:GetObject", "s3:PutObject", "s3:DeleteObject", "s3:AbortMultipartUpload", "s3:ListMultipartUploadParts"], Resource = "${aws_s3_bucket.content.arn}/*" },
      { Effect = "Allow", Action = ["s3:ListBucket", "s3:ListBucketMultipartUploads", "s3:GetBucketCors", "s3:PutBucketCors"], Resource = aws_s3_bucket.content.arn }
    ]
  })
}

# ------------------------------------------------------------------ cluster, discovery, logs
resource "aws_ecs_cluster" "main" {
  name = local.name
  setting {
    name  = "containerInsights"
    value = "enabled"
  }
}

resource "aws_service_discovery_private_dns_namespace" "local" {
  name = "${local.name}.local"
  vpc  = aws_vpc.main.id
}

resource "aws_service_discovery_service" "svc" {
  for_each = local.services
  name     = each.key
  dns_config {
    namespace_id = aws_service_discovery_private_dns_namespace.local.id
    dns_records {
      ttl  = 10
      type = "A"
    }
  }
  health_check_custom_config {
    failure_threshold = 1
  }
}

resource "aws_cloudwatch_log_group" "svc" {
  for_each          = local.services
  name              = "/oep/${var.environment}/${each.key}"
  retention_in_days = 14
}

# ------------------------------------------------------------------ tasks and services
resource "aws_ecs_task_definition" "svc" {
  for_each                 = local.services
  family                   = "${local.name}-${each.key}"
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  cpu                      = each.value.cpu
  memory                   = each.value.memory
  execution_role_arn       = aws_iam_role.execution.arn
  task_role_arn            = aws_iam_role.task.arn

  container_definitions = jsonencode([merge(
    {
      name         = each.key
      image        = "${aws_ecr_repository.svc[each.value.repo].repository_url}:${var.image_tag}"
      essential    = true
      portMappings = each.value.port != null ? [{ containerPort = each.value.port }] : []
      environment  = [for k, v in each.value.env : { name = k, value = v }]
      secrets      = [for k, v in each.value.secrets : { name = k, valueFrom = v }]
      logConfiguration = {
        logDriver = "awslogs"
        options = {
          awslogs-group         = aws_cloudwatch_log_group.svc[each.key].name
          awslogs-region        = var.region
          awslogs-stream-prefix = "ecs"
        }
      }
    },
    each.value.command != null ? { command = each.value.command } : {},
    each.value.healthcheck_cmd != null ? {
      healthCheck = {
        command     = each.value.healthcheck_cmd
        interval    = 15
        timeout     = 5
        retries     = 6
        startPeriod = 90
      }
    } : {},
  )])
}

resource "aws_ecs_service" "svc" {
  for_each                           = local.services
  name                               = each.key
  cluster                            = aws_ecs_cluster.main.id
  task_definition                    = aws_ecs_task_definition.svc[each.key].arn
  desired_count                      = var.desired_count
  launch_type                        = "FARGATE"
  health_check_grace_period_seconds  = each.key == "frontend" ? 60 : null
  deployment_minimum_healthy_percent = 100
  deployment_maximum_percent         = 200

  # a bad release rolls itself back instead of taking the site down
  deployment_circuit_breaker {
    enable   = true
    rollback = true
  }

  network_configuration {
    subnets          = aws_subnet.private[*].id
    security_groups  = [aws_security_group.app.id]
    assign_public_ip = false
  }

  service_registries {
    registry_arn = aws_service_discovery_service.svc[each.key].arn
  }

  dynamic "load_balancer" {
    for_each = each.key == "frontend" ? [1] : []
    content {
      target_group_arn = aws_lb_target_group.web.arn
      container_name   = "frontend"
      container_port   = 80
    }
  }

  depends_on = [aws_lb_listener.http]
  lifecycle {
    ignore_changes = [desired_count] # autoscaling owns it
  }
}

resource "aws_appautoscaling_target" "svc" {
  for_each           = { for k, v in local.services : k => v if v.autoscale }
  service_namespace  = "ecs"
  scalable_dimension = "ecs:service:DesiredCount"
  resource_id        = "service/${aws_ecs_cluster.main.name}/${aws_ecs_service.svc[each.key].name}"
  min_capacity       = var.desired_count
  max_capacity       = 4
}

resource "aws_appautoscaling_policy" "cpu" {
  for_each           = aws_appautoscaling_target.svc
  name               = "${each.key}-cpu"
  policy_type        = "TargetTrackingScaling"
  service_namespace  = each.value.service_namespace
  scalable_dimension = each.value.scalable_dimension
  resource_id        = each.value.resource_id
  target_tracking_scaling_policy_configuration {
    target_value       = 60
    scale_in_cooldown  = 300
    scale_out_cooldown = 60
    predefined_metric_specification {
      predefined_metric_type = "ECSServiceAverageCPUUtilization"
    }
  }
}

# Scheduled Mass Exam pre-warming (15m before T_start -> warm tasks -> restore baseline after T_end)
resource "aws_appautoscaling_scheduled_action" "exam_prewarm_up" {
  for_each           = local.exam_prewarm_targets
  name               = "${each.value.service}-prewarm-up-${each.value.name}"
  service_namespace  = aws_appautoscaling_target.svc[each.value.service].service_namespace
  resource_id        = aws_appautoscaling_target.svc[each.value.service].resource_id
  scalable_dimension = aws_appautoscaling_target.svc[each.value.service].scalable_dimension
  schedule           = each.value.prewarm_schedule
  scalable_target_action {
    min_capacity = each.value.min_capacity
    max_capacity = max(4, each.value.min_capacity)
  }
}

resource "aws_appautoscaling_scheduled_action" "exam_prewarm_down" {
  for_each           = local.exam_prewarm_targets
  name               = "${each.value.service}-prewarm-down-${each.value.name}"
  service_namespace  = aws_appautoscaling_target.svc[each.value.service].service_namespace
  resource_id        = aws_appautoscaling_target.svc[each.value.service].resource_id
  scalable_dimension = aws_appautoscaling_target.svc[each.value.service].scalable_dimension
  schedule           = each.value.scale_back_schedule
  scalable_target_action {
    min_capacity = var.desired_count
    max_capacity = 4
  }
}

# ------------------------------------------------------------------ load balancer + CDN (GW-01 PA-A)
resource "aws_lb" "web" {
  name               = local.name
  load_balancer_type = "application"
  subnets            = aws_subnet.public[*].id
  security_groups    = [aws_security_group.alb.id]
  idle_timeout       = 120
}

resource "aws_lb_target_group" "web" {
  name        = "${local.name}-web"
  port        = 80
  protocol    = "HTTP"
  vpc_id      = aws_vpc.main.id
  target_type = "ip"
  health_check {
    path                = "/healthz"
    matcher             = "200"
    interval            = 15
    healthy_threshold   = 2
    unhealthy_threshold = 4
  }
  deregistration_delay = 30
}

resource "aws_lb_listener" "http" {
  load_balancer_arn = aws_lb.web.arn
  port              = 80
  protocol          = "HTTP"
  default_action {
    type             = "forward"
    target_group_arn = aws_lb_target_group.web.arn
  }
}

data "aws_cloudfront_cache_policy" "disabled" {
  name = "Managed-CachingDisabled"
}
data "aws_cloudfront_cache_policy" "optimized" {
  name = "Managed-CachingOptimized"
}
data "aws_cloudfront_origin_request_policy" "all_viewer" {
  name = "Managed-AllViewer"
}

resource "aws_cloudfront_public_key" "media" {
  name        = "${local.name}-media"
  encoded_key = tls_private_key.cdn.public_key_pem
}

resource "aws_cloudfront_key_group" "media" {
  name  = "${local.name}-media"
  items = [aws_cloudfront_public_key.media.id]
}

resource "aws_cloudfront_origin_access_control" "media" {
  name                              = "${local.name}-media"
  description                       = "CloudFront reads the private content bucket via OAC (PA-A)"
  origin_access_control_origin_type = "s3"
  signing_behavior                  = "always"
  signing_protocol                  = "sigv4"
}

resource "aws_s3_bucket_policy" "content" {
  bucket = aws_s3_bucket.content.id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Sid       = "CloudFrontReadMedia"
      Effect    = "Allow"
      Principal = { Service = "cloudfront.amazonaws.com" }
      Action    = "s3:GetObject"
      Resource  = ["${aws_s3_bucket.content.arn}/hls/*", "${aws_s3_bucket.content.arn}/lesson-contents/*"]
      Condition = { StringEquals = { "AWS:SourceArn" = aws_cloudfront_distribution.site.arn } }
    }]
  })
}

resource "aws_cloudfront_distribution" "site" {
  enabled         = true
  comment         = "OEP ${var.environment}"
  is_ipv6_enabled = true
  price_class     = "PriceClass_200"

  origin {
    origin_id   = "alb"
    domain_name = aws_lb.web.dns_name
    custom_origin_config {
      http_port              = 80
      https_port             = 443
      origin_protocol_policy = "http-only"
      origin_ssl_protocols   = ["TLSv1.2"]
      origin_read_timeout    = 60
    }
  }

  origin {
    origin_id                = "media"
    domain_name              = aws_s3_bucket.content.bucket_regional_domain_name
    origin_access_control_id = aws_cloudfront_origin_access_control.media.id
  }

  ordered_cache_behavior {
    path_pattern           = "/hls/*"
    target_origin_id       = "media"
    viewer_protocol_policy = "redirect-to-https"
    allowed_methods        = ["GET", "HEAD", "OPTIONS"]
    cached_methods         = ["GET", "HEAD"]
    cache_policy_id        = data.aws_cloudfront_cache_policy.optimized.id
    trusted_key_groups     = [aws_cloudfront_key_group.media.id]
    compress               = false
  }

  ordered_cache_behavior {
    path_pattern           = "/lesson-contents/*"
    target_origin_id       = "media"
    viewer_protocol_policy = "redirect-to-https"
    allowed_methods        = ["GET", "HEAD", "OPTIONS"]
    cached_methods         = ["GET", "HEAD"]
    cache_policy_id        = data.aws_cloudfront_cache_policy.optimized.id
    trusted_key_groups     = [aws_cloudfront_key_group.media.id]
    compress               = false
  }

  ordered_cache_behavior {
    path_pattern             = "/api/*"
    target_origin_id         = "alb"
    viewer_protocol_policy   = "redirect-to-https"
    allowed_methods          = ["GET", "HEAD", "OPTIONS", "PUT", "POST", "PATCH", "DELETE"]
    cached_methods           = ["GET", "HEAD"]
    cache_policy_id          = data.aws_cloudfront_cache_policy.disabled.id
    origin_request_policy_id = data.aws_cloudfront_origin_request_policy.all_viewer.id
    compress                 = true
  }

  ordered_cache_behavior {
    path_pattern           = "/assets/*"
    target_origin_id       = "alb"
    viewer_protocol_policy = "redirect-to-https"
    allowed_methods        = ["GET", "HEAD", "OPTIONS"]
    cached_methods         = ["GET", "HEAD"]
    cache_policy_id        = data.aws_cloudfront_cache_policy.optimized.id
    compress               = true
  }

  default_cache_behavior {
    target_origin_id         = "alb"
    viewer_protocol_policy   = "redirect-to-https"
    allowed_methods          = ["GET", "HEAD", "OPTIONS"]
    cached_methods           = ["GET", "HEAD"]
    cache_policy_id          = data.aws_cloudfront_cache_policy.disabled.id
    origin_request_policy_id = data.aws_cloudfront_origin_request_policy.all_viewer.id
    compress                 = true
  }

  restrictions {
    geo_restriction {
      restriction_type = "none"
    }
  }
  viewer_certificate {
    cloudfront_default_certificate = true
  }
}
