using System.Runtime.InteropServices;
using ScanBridge.Core;
using ScanBridge.Core.Models;

namespace ScanBridge.Input;

public class WindowsKeyboardInjector : IKeyboardInjector
{
    private const uint INPUT_KEYBOARD = 1;
    private const uint KEYEVENTF_KEYUP = 0x0002;
    private const uint KEYEVENTF_UNICODE = 0x0004;

    // Virtual Key Codes
    private const ushort VK_RETURN = 0x0D;
    private const ushort VK_TAB = 0x09;
    private const ushort VK_CONTROL = 0x11;
    private const ushort VK_V = 0x56;

    // Hardware Scan Codes (Required for 100% compatibility with Excel, Word, and Chromium)
    private const ushort SCAN_RETURN = 0x1C;
    private const ushort SCAN_TAB = 0x0F;
    private const ushort SCAN_CONTROL = 0x1D;
    private const ushort SCAN_V = 0x2F;

    [StructLayout(LayoutKind.Sequential)]
    public struct INPUT
    {
        public uint type;
        public InputUnion u;
    }

    [StructLayout(LayoutKind.Explicit)]
    public struct InputUnion
    {
        [FieldOffset(0)]
        public MOUSEINPUT mi;

        [FieldOffset(0)]
        public KEYBDINPUT ki;

        [FieldOffset(0)]
        public HARDWAREINPUT hi;
    }

    [StructLayout(LayoutKind.Sequential)]
    public struct KEYBDINPUT
    {
        public ushort wVk;
        public ushort wScan;
        public uint dwFlags;
        public uint time;
        public UIntPtr dwExtraInfo;
    }

    [StructLayout(LayoutKind.Sequential)]
    public struct MOUSEINPUT
    {
        public int dx;
        public int dy;
        public uint mouseData;
        public uint dwFlags;
        public uint time;
        public UIntPtr dwExtraInfo;
    }

    [StructLayout(LayoutKind.Sequential)]
    public struct HARDWAREINPUT
    {
        public uint uMsg;
        public ushort wParamL;
        public ushort wParamH;
    }

    [DllImport("user32.dll", SetLastError = true)]
    private static extern uint SendInput(uint nInputs, [In, MarshalAs(UnmanagedType.LPArray)] INPUT[] pInputs, int cbSize);

    public static int InputStructSize => Marshal.SizeOf<INPUT>();

    public int LastWin32Error { get; private set; }

    private static INPUT CreateKeyInput(ushort vk, ushort scanCode, uint flags)
    {
        return new INPUT
        {
            type = INPUT_KEYBOARD,
            u = new InputUnion
            {
                ki = new KEYBDINPUT
                {
                    wVk = vk,
                    wScan = scanCode,
                    dwFlags = flags,
                    time = 0,
                    dwExtraInfo = UIntPtr.Zero
                }
            }
        };
    }

    private static INPUT CreateUnicodeInput(char c, uint flags)
    {
        return new INPUT
        {
            type = INPUT_KEYBOARD,
            u = new InputUnion
            {
                ki = new KEYBDINPUT
                {
                    wVk = 0,
                    wScan = c,
                    dwFlags = KEYEVENTF_UNICODE | flags,
                    time = 0,
                    dwExtraInfo = UIntPtr.Zero
                }
            }
        };
    }

    public bool InjectText(string text, InputSuffixOption suffix)
    {
        if (string.IsNullOrEmpty(text))
            return false;

        var inputs = new INPUT[text.Length * 2];
        int idx = 0;

        for (int i = 0; i < text.Length; i++)
        {
            char c = text[i];
            inputs[idx++] = CreateUnicodeInput(c, 0);
            inputs[idx++] = CreateUnicodeInput(c, KEYEVENTF_KEYUP);
        }

        uint sent = SendInput((uint)inputs.Length, inputs, Marshal.SizeOf<INPUT>());
        LastWin32Error = Marshal.GetLastWin32Error();

        if (sent != (uint)inputs.Length)
            return false;

        // If a suffix is requested, allow target app to digest the typed characters before sending Enter/Tab
        if (suffix != InputSuffixOption.None)
        {
            Thread.Sleep(50);
            InjectSuffix(suffix);
        }

        return true;
    }

    public bool InjectPaste(InputSuffixOption suffix)
    {
        // 1. Send Ctrl + V
        var inputs = new INPUT[4];
        int idx = 0;

        inputs[idx++] = CreateKeyInput(VK_CONTROL, SCAN_CONTROL, 0);
        inputs[idx++] = CreateKeyInput(VK_V, SCAN_V, 0);
        inputs[idx++] = CreateKeyInput(VK_V, SCAN_V, KEYEVENTF_KEYUP);
        inputs[idx++] = CreateKeyInput(VK_CONTROL, SCAN_CONTROL, KEYEVENTF_KEYUP);

        uint sent = SendInput((uint)inputs.Length, inputs, Marshal.SizeOf<INPUT>());
        LastWin32Error = Marshal.GetLastWin32Error();

        if (sent != (uint)inputs.Length)
            return false;

        // 2. Critical for Excel & Office: Give Excel's UI thread 65ms to complete the paste
        // into the active cell BEFORE sending the Enter key.
        if (suffix != InputSuffixOption.None)
        {
            Thread.Sleep(65);
            InjectSuffix(suffix);
        }

        return true;
    }

    public bool InjectSuffix(InputSuffixOption suffix)
    {
        ushort vk;
        ushort scanCode;

        switch (suffix)
        {
            case InputSuffixOption.Enter:
                vk = VK_RETURN;
                scanCode = SCAN_RETURN;
                break;
            case InputSuffixOption.Tab:
                vk = VK_TAB;
                scanCode = SCAN_TAB;
                break;
            default:
                return true;
        }

        // Key Down with hardware scan code
        var down = new INPUT[1] { CreateKeyInput(vk, scanCode, 0) };
        uint sentDown = SendInput(1, down, Marshal.SizeOf<INPUT>());

        // 25ms keystroke hold duration so Excel/Windows registers full keypress cycle
        Thread.Sleep(25);

        // Key Up
        var up = new INPUT[1] { CreateKeyInput(vk, scanCode, KEYEVENTF_KEYUP) };
        uint sentUp = SendInput(1, up, Marshal.SizeOf<INPUT>());

        LastWin32Error = Marshal.GetLastWin32Error();

        return sentDown == 1 && sentUp == 1;
    }
}
