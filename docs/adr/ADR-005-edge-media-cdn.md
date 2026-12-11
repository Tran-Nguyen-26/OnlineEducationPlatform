# ADR-005: Edge Media Delivery Architecture (`GW-01` — PA-A CloudFront OAC + Signed URLs)

- **Status:** Accepted (Implemented across `ec2-demo` and `ecs-managed`)
- **Date:** 2026-12-06
- **Scope:** Wave 5 (`GW-01`, `M03`, `DS-04`)

## Context
Online Education Platform (OEP) delivers HLS video segments (`.ts`, `.m3u8`) and downloadable/inline learning materials (`lesson-contents/*`, PDFs, slides, documents) stored in a private AWS S3 bucket (`aws_s3_bucket.content`).

Direct S3 presigned URLs work for small prototypes, but at production scale (hundreds of concurrent learners watching 720p HLS streams):
1. Every `.ts` segment hit goes directly to S3 origin with higher latency and S3 standard data-transfer-out pricing.
2. Bucket URLs expose the S3 bucket hostname and cannot leverage global edge caching for shared HLS segments.
3. Access control must remain fail-closed: only authenticated, enrolled learners (verified by `core-lms-service` against `EnrollmentStatus`, `ARCHIVED_STATIC` quota, and single-active-stream lock) may obtain time-bounded media access.

Two options were evaluated in `docs/ALIGNMENT_GAP_REPORT.md` (`GW-01`):
- **PA-A (AWS Native):** CloudFront distribution with S3 Origin Access Control (OAC, SigV4) + RSA-2048 Key Group Trusted Signers; backend signs short-lived CloudFront URLs for `/hls/*` and `/lesson-contents/*` via `CdnUrlSigner.java` (`StorageService.mediaViewUrl(...)`).
- **PA-B (Hybrid Multi-Cloud):** Cloudflare R2 + Cloudflare Worker HMAC token verification.

## Decision
We select **PA-A: AWS CloudFront + S3 OAC + RSA-2048 Key Group Signed URLs**.

### Rationale
1. **Single-Cloud Operational Simplicity:** All compute (ECS Fargate / EC2), data (RDS, ElastiCache, Amazon MQ), storage (S3), and secrets (Secrets Manager) already live in AWS Terraform (`infra/aws/{ec2-demo,ecs-managed}`). PA-A requires zero cross-cloud IAM credentials, zero external Worker deployment pipelines, and zero S3-to-R2 replication lag.
2. **Defense-in-Depth Bucket Privacy:** `aws_s3_bucket_public_access_block` blocks all public access; the S3 bucket policy restricts `s3:GetObject` exclusively to `Service = cloudfront.amazonaws.com` scoped by `AWS:SourceArn` AND only to the `/hls/*` and `/lesson-contents/*` prefixes. Private prefixes (`uploads/`, `avatars/`, `submissions/`, `subtitles/` raw uploads) remain completely unreachable through CloudFront.
3. **Edge Caching with Short TTL Enforcement:** `CdnUrlSigner` signs URLs using RSA-SHA1 (CloudFront canned policy) with key pair ID + PKCS#8 private key injected via AWS Secrets Manager (`CDN_BASE_URL`, `CDN_KEY_PAIR_ID`, `CDN_PRIVATE_KEY_B64`). CloudFront validates signatures at the edge and caches `.ts` segments with `Managed-CachingOptimized` (`compress = false` for binary media), while `/api/*` remains `Managed-CachingDisabled` with `Managed-AllViewer`.
4. **Seamless Local/Dev Fallback:** When `CDN_BASE_URL` is blank (local MinIO / CI / Testcontainers), `StorageService.mediaViewUrl(...)` transparently falls back to S3 presigned GET URLs with zero behavioral divergence.

## Consequences
- **Positive:**
  - Consistent Terraform architecture across both `infra/aws/ec2-demo` and `infra/aws/ecs-managed`.
  - Lower origin load and lower TTFF (Time To First Frame) for HLS playback.
  - Zero unauthorized hotlinking: unsigned or expired requests to `/hls/*` and `/lesson-contents/*` receive HTTP `403` directly from CloudFront edge.
- **Trade-offs & Mitigations:**
  - *Key Rotation:* Rotate by adding a second `aws_cloudfront_public_key` into `aws_cloudfront_key_group.media`, updating `CDN_KEY_PAIR_ID` & `CDN_PRIVATE_KEY_B64`, waiting > `oep.cdn.url-ttl-seconds` (default 2h), then removing the old key.
  - *Single-Stream Lock:* Because HLS segments are signed per playlist fetch, `HlsPlaylistService` rewrites variant playlists dynamically and `useStreamHeartbeat` enforces the 30-second Last-Wins Redis lock (`stream:lock:{userId}`) continuously during playback.
