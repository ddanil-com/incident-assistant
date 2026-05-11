package com.incident

sealed class AppException(message: String) : RuntimeException(message)

class AuthException(message: String) : AppException(message)
class RetryableException(message: String) : AppException(message)
class ValidationException(message: String) : AppException(message)
