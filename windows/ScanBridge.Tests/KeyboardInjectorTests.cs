using ScanBridge.Core.Models;
using ScanBridge.Input;
using Xunit;

namespace ScanBridge.Tests;

public class KeyboardInjectorTests
{
    [Fact]
    public void InputStructSize_Is40BytesOn64Bit()
    {
        if (Environment.Is64BitProcess)
        {
            Assert.Equal(40, WindowsKeyboardInjector.InputStructSize);
        }
    }

    [Fact]
    public void InjectText_EmptyOrNull_ReturnsFalse()
    {
        var injector = new WindowsKeyboardInjector();
        Assert.False(injector.InjectText("", InputSuffixOption.Enter));
        Assert.False(injector.InjectText(null!, InputSuffixOption.None));
    }

    [Theory]
    [InlineData("0123456789", InputSuffixOption.None)]
    [InlineData("MA123050949IN", InputSuffixOption.Enter)]
    [InlineData("PRODUCT-CODE#99", InputSuffixOption.Tab)]
    public void InjectText_ValidString_HandlesInputCorrectly(string text, InputSuffixOption suffix)
    {
        var injector = new WindowsKeyboardInjector();
        bool result = injector.InjectText(text, suffix);

        // If executed in an interactive desktop session, result is true.
        // If executed in a non-interactive background agent / CI process, Windows returns ERROR_ACCESS_DENIED (5).
        if (!result)
        {
            Assert.Equal(5, injector.LastWin32Error); // ERROR_ACCESS_DENIED
        }
        else
        {
            Assert.True(result);
        }
    }

    [Theory]
    [InlineData(InputSuffixOption.None)]
    [InlineData(InputSuffixOption.Enter)]
    [InlineData(InputSuffixOption.Tab)]
    public void InjectPaste_HandlesInputCorrectly(InputSuffixOption suffix)
    {
        var injector = new WindowsKeyboardInjector();
        bool result = injector.InjectPaste(suffix);

        if (!result)
        {
            Assert.Equal(5, injector.LastWin32Error); // ERROR_ACCESS_DENIED in CI/non-interactive
        }
        else
        {
            Assert.True(result);
        }
    }

    [Theory]
    [InlineData(InputSuffixOption.Enter)]
    [InlineData(InputSuffixOption.Tab)]
    public void InjectSuffix_HandlesInputCorrectly(InputSuffixOption suffix)
    {
        var injector = new WindowsKeyboardInjector();
        bool result = injector.InjectSuffix(suffix);

        if (!result)
        {
            Assert.Equal(5, injector.LastWin32Error);
        }
        else
        {
            Assert.True(result);
        }
    }

    [Theory]
    [InlineData("1.0.0", "1.1.0", true)]
    [InlineData("1.1.0", "1.2.0", true)]
    [InlineData("1.1.0", "v1.2.0", true)]
    [InlineData("1.1.0", "1.1.0", false)]
    [InlineData("1.2.0", "1.1.0", false)]
    [InlineData("2.0.0", "1.9.9", false)]
    public void VersionHelper_DetectsNewerVersions(string current, string remote, bool expected)
    {
        bool isNewer = VersionHelper.IsNewerVersion(current, remote);
        Assert.Equal(expected, isNewer);
    }
}
