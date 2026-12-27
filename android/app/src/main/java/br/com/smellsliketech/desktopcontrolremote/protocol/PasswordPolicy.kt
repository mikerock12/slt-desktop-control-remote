package br.com.smellsliketech.desktopcontrolremote.protocol

data class PasswordValidationResult(
    val isValid: Boolean,
    val hasExactLength: Boolean,
    val hasUppercase: Boolean,
    val hasLowercase: Boolean,
    val hasDigit: Boolean,
    val hasSpecial: Boolean,
    val hasNoInvalidWhitespace: Boolean,
    val currentLength: Int,
    val summary: String
)

object PasswordPolicy {
    const val REQUIRED_LENGTH = 12

    private fun isSpecialChar(c: Char): Boolean =
        !c.isLetterOrDigit() && !c.isWhitespace() && !c.isISOControl() && c.code in 0x21..0x7E

    fun validate(password: String): PasswordValidationResult {
        val hasExactLength = password.length == REQUIRED_LENGTH
        var hasUpper = false
        var hasLower = false
        var hasDigit = false
        var hasSpecial = false
        var hasNoWhitespace = true

        for (c in password) {
            when {
                c.isWhitespace() || c.isISOControl() -> hasNoWhitespace = false
                c in 'A'..'Z' -> hasUpper = true
                c in 'a'..'z' -> hasLower = true
                c in '0'..'9' -> hasDigit = true
                isSpecialChar(c) -> hasSpecial = true
            }
        }

        val isValid = hasExactLength && hasUpper && hasLower && hasDigit && hasSpecial && hasNoWhitespace
        val missing = buildList {
            if (!hasExactLength) add("exatamente $REQUIRED_LENGTH caracteres (${password.length}/$REQUIRED_LENGTH)")
            if (!hasUpper) add("1 letra maiúscula")
            if (!hasLower) add("1 letra minúscula")
            if (!hasDigit) add("1 número")
            if (!hasSpecial) add("1 caractere especial")
            if (!hasNoWhitespace) add("sem espaços")
        }

        val summary = if (isValid) {
            "Senha forte válida (12 caracteres)."
        } else {
            "Falta: ${missing.joinToString(", ")}."
        }

        return PasswordValidationResult(
            isValid = isValid,
            hasExactLength = hasExactLength,
            hasUppercase = hasUpper,
            hasLowercase = hasLower,
            hasDigit = hasDigit,
            hasSpecial = hasSpecial,
            hasNoInvalidWhitespace = hasNoWhitespace,
            currentLength = password.length,
            summary = summary
        )
    }
}
