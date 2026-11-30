"""Frozen OTP limits for slice S2.

The numbers are repeated in the policy block of docs/auth-otp-contract.md.
Send windows count across purposes, so switching purpose does not reset a limit.
Per-IP is best-effort and is not a security boundary. See client_ip.py.
"""

OTP_LENGTH = 6
OTP_MAX_ATTEMPTS = 5
OTP_RESEND_COOLDOWN_SECONDS = 60
OTP_SEND_WINDOW_15MIN_SECONDS = 900
OTP_SENDS_PER_PHONE_15MIN = 3
OTP_SENDS_PER_PHONE_HOUR = 5
OTP_SENDS_PER_PHONE_DAY = 10
OTP_SENDS_PER_DEVICE_HOUR = 5
OTP_SENDS_PER_DEVICE_DAY = 10
# Applied only when client_ip() returns an address.
OTP_SENDS_PER_IP_HOUR = 30
