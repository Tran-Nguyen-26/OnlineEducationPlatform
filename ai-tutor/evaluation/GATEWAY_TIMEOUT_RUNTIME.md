# Gateway AI send timer runtime check — 05/12/2026

The original two public-chat HTTP 504 responses were traced to the gateway's
default 35-second Resilience4j time limiter. The JSON AI send route now names
the dedicated `aiTutorSend` circuit breaker with a 95-second time limiter and
a 100-second gateway response timeout.

`AiTutorTimeLimiterRuntimeTest` starts the real gateway Spring context on a
random local port, obtains its configured reactive circuit breaker factory,
and passes a response that takes 37 seconds through `aiTutorSend`. The opt-in
test completed with `completed`, rather than the timeout fallback. Maven's
report recorded 1 test, 0 errors and 0 failures. Reproduce with:

```powershell
$env:OEP_SLOW_GATEWAY_TEST='true'
mvn -pl api-gateway -am '-Dtest=AiTutorTimeLimiterRuntimeTest' '-Dsurefire.failIfNoSpecifiedTests=false' test
```

This checks the runtime timer binding after the old 35-second boundary. It
does not send a public Student request through Gateway → M2 → M7, so a delayed
end-to-end chat and provider-inclusive latency measurement remain open.
The test is opt-in because it deliberately waits 37 seconds.
The regular Gateway suite then passed 14 tests with this slow test skipped.
