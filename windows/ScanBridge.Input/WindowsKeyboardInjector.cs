using System.Runtime.InteropServices;
using ScanBridge.Core;
using ScanBridge.Core.Models;

namespace ScanBridge.Input;

public class WindowsKeyboardInjector : IKeyboardInjector
{
    private const uint INPUT_KEYBOARD = 1;
    private const uint KEYEVENTF_KEYUP = 0x0002;
    private const uint KEYEVENTF_UNICODE = 0x0004;
    private const uint KEYEVENTF_SCANCODE = 0x0008;

    // Virtual Key Codes
    private const ushort VK_RETURN = 0x0D;
    private const ushort VK_TAB = 0x09;
    private const ushort VK_CONTROL = 0x11;
    private const ushort VK_LCONTROL = 0xA2;
    private const ushort VK_RCONTROL = 0xA3;
    private const ushort VK_SHIFT = 0x10;
    private const ushort VK_MENU = 0x12; // Alt
    private const ushort VK_V = 0x56;

    // Hardware Scan Codes (Set 1 Scan Codes required for 100% compatibility with Excel, Word, Sheets)
    private const ushort SCAN_RETURN = 0x1C;
    private const ushort SCAN_TAB = 0x0F;
    private const ushort SCAN_CONTROL = 0x1D;
    private const ushort SCAN_V = 0x2F;
    private const ushort SCAN_SHIFT = 0x2A;
    private const ushort SCAN_ALT = 0x38;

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

    [DllImport("user32.dll")]
    private static extern short GetKeyState(int nVirtKey);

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

        // Paced keystroke delivery: Dispatch character-by-character with 1ms inter-character delay
        // to prevent fast-typing buffer drops in browsers, Excel, ERPs, and POS software
        for (int i = 0; i < text.Length; i++)
        {
            char c = text[i];
            var charInputs = new INPUT[2];
            charInputs[0] = CreateUnicodeInput(c, 0);
            charInputs[1] = CreateUnicodeInput(c, KEYEVENTF_KEYUP);

            uint sent = SendInput((uint)charInputs.Length, charInputs, Marshal.SizeOf<INPUT>());
            if (sent != (uint)charInputs.Length)
            {
                LastWin32Error = Marshal.GetLastWin32Error();
                return false;
            }

            if (text.Length > 1 && i < text.Length - 1)
            {
                Thread.Sleep(1);
            }
        }

        // Allow target spreadsheet/field time to ingest the typed characters before sending Enter/Tab
        if (suffix != InputSuffixOption.None)
        {
            Thread.Sleep(80);
            InjectSuffix(suffix);
        }

        return true;
    }

    public bool InjectPaste(InputSuffixOption suffix)
    {
        return InjectPaste(suffix, 120);
    }

    public bool InjectPaste(InputSuffixOption suffix, int settleDelayMs)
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

        // 2. Critical for Excel, Google Sheets, and Chromium:
        // Give the active cell / DOM settleDelayMs to commit the pasted clipboard content
        // BEFORE sending the Enter key.
        if (suffix != InputSuffixOption.None)
        {
            Thread.Sleep(Math.Max(80, settleDelayMs));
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

        // Step 1: Only release Ctrl if Control is logically held down in the input queue.
        // CRITICAL BUG FIX FOR EXCEL & GOOGLE SHEETS:
        // NEVER send KEYEVENTF_KEYUP for VK_MENU (Alt) or VK_SHIFT!
        // In Microsoft Excel, LibreOffice Calc, and Google Sheets (Chrome/Edge),
        // simulating an Alt key release causes Windows to fire WM_SYSCOMMAND (SC_KEYMENU),
        // which instantly shifts focus from the active spreadsheet cell to the Ribbon / Menu bar.
        // When the cell loses focus, the subsequent Enter keystroke is consumed by the Menu bar
        // instead of committing the cell and jumping to the next row!
        if ((GetKeyState(VK_CONTROL) & 0x8000) != 0 || (GetKeyState(VK_LCONTROL) & 0x8000) != 0)
        {
            var releaseCtrl = new INPUT[]
            {
                CreateKeyInput(VK_CONTROL, SCAN_CONTROL, KEYEVENTF_KEYUP),
                CreateKeyInput(VK_LCONTROL, SCAN_CONTROL, KEYEVENTF_KEYUP)
            };
            SendInput((uint)releaseCtrl.Length, releaseCtrl, Marshal.SizeOf<INPUT>());
            Thread.Sleep(10);
        }

        // Step 2: Key Down (Virtual Key + Hardware Scan Code)
        var down = new INPUT[1] { CreateKeyInput(vk, scanCode, 0) };
        uint sentDown = SendInput(1, down, Marshal.SizeOf<INPUT>());

        // 40ms key-hold duration so spreadsheet UI threads reliably register the key down cycle
        Thread.Sleep(40);

        // Step 3: Key Up
        var up = new INPUT[1] { CreateKeyInput(vk, scanCode, KEYEVENTF_KEYUP) };
        uint sentUp = SendInput(1, up, Marshal.SizeOf<INPUT>());

        LastWin32Error = Marshal.GetLastWin32Error();

        return sentDown == 1 && sentUp == 1;
    }
}
