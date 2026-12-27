using System.Security.Cryptography;

namespace SltDesktopControlRemote.Core;

public sealed record PasswordValidationResult(
    bool IsValid,
    bool HasExactLength,
    bool HasUppercase,
    bool HasLowercase,
    bool HasDigit,
    bool HasSpecial,
    bool HasNoInvalidWhitespace,
    int CurrentLength,
    string Summary
);

public static class PasswordPolicy
{
    public const int RequiredLength = 12;
    public const string UpperChars = "ABCDEFGHJKLMNPQRSTUVWXYZ";
    public const string LowerChars = "abcdefghijkmnopqrstuvwxyz";
    public const string DigitChars = "23456789";
    public const string SpecialChars = "!@#$%^&*()-_=+[]{}.,:?";

    public static bool IsSpecialChar(char c) =>
        !char.IsLetterOrDigit(c) && !char.IsWhiteSpace(c) && !char.IsControl(c) && c >= 0x21 && c <= 0x7E;

    public static PasswordValidationResult Validate(string? password)
    {
        var value = password ?? string.Empty;
        var hasExactLength = value.Length == RequiredLength;
        var hasUpper = false;
        var hasLower = false;
        var hasDigit = false;
        var hasSpecial = false;
        var hasNoWhitespace = true;

        foreach (var c in value)
        {
            if (char.IsWhiteSpace(c) || char.IsControl(c))
            {
                hasNoWhitespace = false;
            }
            else if (c is >= 'A' and <= 'Z')
            {
                hasUpper = true;
            }
            else if (c is >= 'a' and <= 'z')
            {
                hasLower = true;
            }
            else if (c is >= '0' and <= '9')
            {
                hasDigit = true;
            }
            else if (IsSpecialChar(c))
            {
                hasSpecial = true;
            }
        }

        var isValid = hasExactLength && hasUpper && hasLower && hasDigit && hasSpecial && hasNoWhitespace;
        var missing = new List<string>();
        if (!hasExactLength) missing.Add($"exatamente {RequiredLength} caracteres ({value.Length}/{RequiredLength})");
        if (!hasUpper) missing.Add("1 letra maiúscula");
        if (!hasLower) missing.Add("1 letra minúscula");
        if (!hasDigit) missing.Add("1 número");
        if (!hasSpecial) missing.Add("1 caractere especial");
        if (!hasNoWhitespace) missing.Add("sem espaços");

        var summary = isValid
            ? "Senha forte válida (12 caracteres)."
            : "Falta: " + string.Join(", ", missing) + ".";

        return new PasswordValidationResult(
            isValid,
            hasExactLength,
            hasUpper,
            hasLower,
            hasDigit,
            hasSpecial,
            hasNoWhitespace,
            value.Length,
            summary
        );
    }

    public static string GenerateStrongPassword()
    {
        var all = UpperChars + LowerChars + DigitChars + SpecialChars;
        var chars = new char[RequiredLength];

        chars[0] = Pick(UpperChars);
        chars[1] = Pick(UpperChars);
        chars[2] = Pick(LowerChars);
        chars[3] = Pick(LowerChars);
        chars[4] = Pick(DigitChars);
        chars[5] = Pick(DigitChars);
        chars[6] = Pick(SpecialChars);
        chars[7] = Pick(SpecialChars);

        for (var i = 8; i < RequiredLength; i++)
        {
            chars[i] = Pick(all);
        }

        for (var i = chars.Length - 1; i > 0; i--)
        {
            var j = RandomNumberGenerator.GetInt32(i + 1);
            (chars[i], chars[j]) = (chars[j], chars[i]);
        }

        return new string(chars);
    }

    private static char Pick(string alphabet) =>
        alphabet[RandomNumberGenerator.GetInt32(alphabet.Length)];
}
