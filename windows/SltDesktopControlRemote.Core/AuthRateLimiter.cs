namespace SltDesktopControlRemote.Core;

public sealed class AuthRateLimiter
{
    public const int MaxFailedAttempts = 5;
    private readonly TimeSpan _lockoutDuration;
    private readonly Func<DateTimeOffset> _clock;
    private readonly object _lock = new();
    private int _failedAttempts;
    private DateTimeOffset? _lockedUntil;

    public AuthRateLimiter(TimeSpan? lockoutDuration = null, Func<DateTimeOffset>? clock = null)
    {
        _lockoutDuration = lockoutDuration ?? TimeSpan.FromSeconds(30);
        _clock = clock ?? (() => DateTimeOffset.UtcNow);
    }

    public bool IsLocked(out int retryAfterSeconds)
    {
        lock (_lock)
        {
            if (_lockedUntil is null)
            {
                retryAfterSeconds = 0;
                return false;
            }

            var remaining = _lockedUntil.Value - _clock();
            if (remaining <= TimeSpan.Zero)
            {
                _lockedUntil = null;
                _failedAttempts = 0;
                retryAfterSeconds = 0;
                return false;
            }

            retryAfterSeconds = (int)Math.Ceiling(remaining.TotalSeconds);
            return true;
        }
    }

    public (bool NowLocked, int RemainingAttempts, int RetryAfterSeconds) RecordFailure()
    {
        lock (_lock)
        {
            _failedAttempts++;
            if (_failedAttempts >= MaxFailedAttempts)
            {
                _lockedUntil = _clock() + _lockoutDuration;
                return (true, 0, (int)Math.Ceiling(_lockoutDuration.TotalSeconds));
            }
            return (false, MaxFailedAttempts - _failedAttempts, 0);
        }
    }

    public void RecordSuccess()
    {
        lock (_lock)
        {
            _failedAttempts = 0;
            _lockedUntil = null;
        }
    }
}
