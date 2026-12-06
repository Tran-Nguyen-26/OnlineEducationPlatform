# ------------------------------------------------------------------ GitHub Actions -> AWS without stored keys (OIDC)
# The "Deploy to EC2" workflow exchanges its short-lived GitHub token for this role. The role can only run shell commands
# on THIS instance through SSM, and only a job that runs in the GitHub environment named below can assume it.
variable "github_repo" {
  description = "owner/name of the GitHub repository allowed to deploy"
  default     = "Tran-Nguyen-26/OnlineEducationPlatform"
}

# GitHub now puts the immutable numeric ids in the OIDC subject: repo:<owner>@<owner_id>/<repo>@<repo_id>:environment:<env>
# (look at "sub" in the Diagnose step of a Deploy run). Matching on the ids means a deleted-and-recreated repo with the same
# name cannot assume the role.
variable "github_owner_id" {
  description = "Numeric id of the GitHub owner (user or organisation)"
  default     = "204847246"
}

variable "github_repo_id" {
  description = "Numeric id of the GitHub repository"
  default     = "1412872919"
}

variable "github_environment" {
  description = "GitHub environment whose jobs may assume the deploy role (put required reviewers on it in the repo settings)"
  default     = "production"
}

resource "aws_iam_openid_connect_provider" "github" {
  url            = "https://token.actions.githubusercontent.com"
  client_id_list = ["sts.amazonaws.com"]
  # Required by older AWS provider versions; AWS validates GitHub's certificate chain itself.
  thumbprint_list = ["6938fd4d98bab03faadb97b34396831e3780aea1", "1c58a3a8518e8759bf075b76b750d4f2df264fcd"]
}

resource "aws_iam_role" "github_deploy" {
  name                 = "oep-${var.environment}-github-deploy"
  max_session_duration = 3600
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Principal = { Federated = aws_iam_openid_connect_provider.github.arn }
      Action    = "sts:AssumeRoleWithWebIdentity"
      Condition = {
        StringEquals = {
          "token.actions.githubusercontent.com:aud" = "sts.amazonaws.com"
          "token.actions.githubusercontent.com:sub" = [
            "repo:${split("/", var.github_repo)[0]}@${var.github_owner_id}/${split("/", var.github_repo)[1]}@${var.github_repo_id}:environment:${var.github_environment}",
            "repo:${var.github_repo}:environment:${var.github_environment}", # older subject format, still accepted
          ]
        }
      }
    }]
  })
}

resource "aws_iam_role_policy" "github_deploy" {
  name = "run-deploy-on-the-instance"
  role = aws_iam_role.github_deploy.id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Sid    = "RunShellOnThisInstanceOnly"
        Effect = "Allow"
        Action = "ssm:SendCommand"
        Resource = [
          "arn:aws:ec2:${var.region}:${data.aws_caller_identity.me.account_id}:instance/${aws_instance.app.id}",
          "arn:aws:ssm:${var.region}::document/AWS-RunShellScript",
        ]
      },
      {
        Sid      = "ReadCommandResults"
        Effect   = "Allow"
        Action   = ["ssm:GetCommandInvocation", "ssm:ListCommandInvocations"]
        Resource = "*" # these two actions do not support resource-level permissions
      },
    ]
  })
}

output "github_deploy_role_arn" {
  description = "Store this as the GitHub repository secret AWS_ROLE_ARN (used by the Deploy to EC2 workflow)"
  value       = aws_iam_role.github_deploy.arn
}
