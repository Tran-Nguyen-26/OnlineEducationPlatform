variable "region" {
  description = "This account's SCP only allows ap-southeast-2 (Sydney)"
  type        = string
  default     = "ap-southeast-2"
}

variable "environment" {
  type    = string
  default = "demo"
}

variable "instance_type" {
  description = "2 vCPU / 4 GB (+4 GB swap) c7i-flex.large fits Free-Plan baseline (~$2.4/day 24x7 or ~$0.9/day when stopped idle). Recommended: m7i-flex.large (8 GB, ~$0.36/day extra) when running full AI Tutor + 1,000-user demo."
  type        = string
  default     = "c7i-flex.large"
}

variable "repo_url" {
  description = "Git URL the instance clones (use an HTTPS URL; add a token for a private repo)"
  type        = string
}

variable "repo_branch" {
  type    = string
  default = "build/deploy-prep"
}

variable "seed_demo_data" {
  description = "Load the sample teachers/students/courses (profile demo)"
  type        = bool
  default     = true
}

variable "ssh_cidr" {
  description = "CIDR allowed to SSH (22). Empty = no SSH at all (use SSM Session Manager)."
  type        = string
  default     = ""
}

variable "bucket_name" {
  description = "Globally-unique S3 bucket for lesson content and submissions. Empty = oep-<account>-<region>."
  type        = string
  default     = ""
}
