using System;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.IO;
using System.Linq;
using System.Runtime.InteropServices;
using System.Threading;
using System.Windows.Forms;
using Microsoft.Win32;

namespace ShieldRemote
{
    static class Program
    {
        [DllImport("user32.dll")]
        static extern bool SetProcessDPIAware();

        public const string ShowEvent = "Local\\ShieldRemoteShow";

        [STAThread]
        static void Main()
        {
            bool created;
            using (new Mutex(true, "Local\\ShieldRemoteApp", out created))
            {
                if (!created)
                {
                    // Already running: ask that copy to open its panel.
                    EventWaitHandle ev;
                    if (EventWaitHandle.TryOpenExisting(ShowEvent, out ev)) using (ev) ev.Set();
                    return;
                }
                SetProcessDPIAware();
                Application.EnableVisualStyles();
                Application.SetCompatibleTextRenderingDefault(false);
                Application.Run(new TrayApp());
            }
        }
    }

    sealed class TrayApp : ApplicationContext
    {
        const string RunKey = @"Software\Microsoft\Windows\CurrentVersion\Run", RunName = "ShieldRemote";
        readonly Shield shield;
        readonly Panel panel;
        readonly NotifyIcon tray;
        readonly Icon iconOff = MakeIcon(Color.FromArgb(225, 225, 230));
        readonly Settings cfg;
        readonly ContextMenuStrip menu = new ContextMenuStrip();
        Icon iconOn;
        HotkeyWindow hotkey;
        SettingsForm settings;

        public TrayApp()
        {
            cfg = Settings.Load(Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "ShieldRemote"));
            shield = new Shield(cfg, 6466, 6467);
            panel = new Panel(shield, cfg);
            var unused = panel.Handle;  // So changes from the network can be marshalled to it.

            tray = new NotifyIcon { Icon = iconOff, Text = "TV Remote", Visible = true, ContextMenuStrip = menu };
            tray.MouseUp += (s, e) =>
            {
                if (e.Button != MouseButtons.Left) return;
                if (panel.Visible) panel.HidePanel();
                // A click on the icon while open first hides the panel by deactivating it; don't reopen.
                else if ((DateTime.Now - panel.HiddenAt).TotalMilliseconds > 300) panel.ShowNearTray();
            };

            shield.Changed += () =>
            {
                try { panel.BeginInvoke(new Action(() => { panel.OnShieldChanged(); UpdateTray(); })); }
                catch (InvalidOperationException) { /* Closing. */ }
            };
            panel.SettingsWanted += OpenSettings;
            Apply();
            shield.Start();

            var showEvent = new EventWaitHandle(false, EventResetMode.AutoReset, Program.ShowEvent);
            new Thread(() =>
            {
                while (showEvent.WaitOne())
                    panel.BeginInvoke(new Action(() => { if (!panel.Visible) panel.ShowNearTray(); else panel.Activate(); }));
            }) { IsBackground = true }.Start();
            if (Environment.GetCommandLineArgs().Contains("--show") || string.IsNullOrEmpty(cfg.Host)) panel.ShowNearTray();
            UpdateTray();
        }

        /// <summary>Puts the settings to work: colour, shortcut and menu.</summary>
        void Apply()
        {
            iconOn = MakeIcon(cfg.AccentColor());
            if (hotkey != null) hotkey.DestroyHandle();
            hotkey = new HotkeyWindow(cfg.Hotkey, () => { if (panel.Visible) panel.HidePanel(); else panel.ShowNearTray(); });
            menu.Items.Clear();
            menu.Items.Add("Open remote" + (hotkey.Works ? "   (" + cfg.Hotkey + ")" : ""), null, (s, e) => panel.ShowNearTray());
            if (!hotkey.Works && cfg.Hotkey != "") menu.Items.Add(new ToolStripMenuItem("Shortcut " + cfg.Hotkey + " is used by another app") { Enabled = false });
            menu.Items.Add("Settings…", null, (s, e) => OpenSettings());
            menu.Items.Add("Switch TV…", null, (s, e) => { panel.ShowNearTray(); panel.ChooseTv(); });
            menu.Items.Add("Pair again", null, (s, e) => { panel.ShowNearTray(); panel.PairAgain(); });
            menu.Items.Add(new ToolStripSeparator());
            menu.Items.Add("Quit", null, (s, e) => Quit());
            panel.OnShieldChanged();
            UpdateTray();
        }

        void OpenSettings()
        {
            if (settings != null) { settings.Activate(); return; }
            string host = cfg.Host;
            // Let go of the shortcut, so it can be typed into its box.
            if (hotkey != null) { hotkey.DestroyHandle(); hotkey = null; }
            settings = new SettingsForm(cfg, shield.App, IsStartup());
            settings.FormClosed += (s, e) =>
            {
                if (settings.DialogResult == DialogResult.OK)
                {
                    SetStartup(settings.WantStartup);
                    if (cfg.Host != host) shield.Restart();
                }
                settings.Dispose();
                settings = null;
                Apply();
            };
            settings.Show();
            settings.Activate();
        }

        void UpdateTray()
        {
            bool on = shield.State == Link.Ready;
            tray.Icon = on ? iconOn : iconOff;
            string name = cfg.Name.Length > 40 ? cfg.Name.Substring(0, 40) : cfg.Name;
            tray.Text = name + " · " + (on ? "connected" : shield.State == Link.NeedsPairing ? "not paired" : "offline");
        }

        internal static bool IsStartup()
        {
            using (var k = Registry.CurrentUser.OpenSubKey(RunKey)) return k != null && k.GetValue(RunName) != null;
        }

        internal static void SetStartup(bool on)
        {
            using (var k = Registry.CurrentUser.CreateSubKey(RunKey))
            {
                if (on) k.SetValue(RunName, "\"" + Application.ExecutablePath + "\"");
                else k.DeleteValue(RunName, false);
            }
        }

        void Quit()
        {
            tray.Visible = false;
            if (hotkey != null) hotkey.DestroyHandle();
            shield.Stop();
            ExitThread();
        }

        /// <summary>A little remote: a ring over two buttons, in the accent colour while connected.</summary>
        static Icon MakeIcon(Color col)
        {
            using (var bmp = new Bitmap(32, 32))
            {
                using (var g = Graphics.FromImage(bmp))
                {
                    g.SmoothingMode = SmoothingMode.AntiAlias;
                    using (var p = new Pen(col, 2.6f))
                    using (var b = new SolidBrush(col))
                    using (var body = Panel.Round(new RectangleF(8, 2, 16, 28), 6))
                    {
                        g.DrawPath(p, body);
                        g.FillEllipse(b, 12, 7, 8, 8);
                        g.FillEllipse(b, 12, 20, 3.4f, 3.4f);
                        g.FillEllipse(b, 16.8f, 20, 3.4f, 3.4f);
                    }
                }
                return Icon.FromHandle(bmp.GetHicon());
            }
        }
    }

    /// <summary>The shortcut that works from any app.</summary>
    sealed class HotkeyWindow : NativeWindow
    {
        [DllImport("user32.dll")]
        static extern bool RegisterHotKey(IntPtr hwnd, int id, uint mods, uint key);
        readonly Action act;
        public readonly bool Works;

        public HotkeyWindow(string combo, Action act)
        {
            this.act = act;
            CreateHandle(new CreateParams());
            uint mods = 0x4000;  // No repeats while held.
            Keys key = Keys.None;
            foreach (var part in combo.Split('+').Select(p => p.Trim().ToLowerInvariant()))
            {
                if (part == "ctrl") mods |= 2;
                else if (part == "alt") mods |= 1;
                else if (part == "shift") mods |= 4;
                else if (part == "win") mods |= 8;
                else Enum.TryParse(part, true, out key);
            }
            Works = key != Keys.None && RegisterHotKey(Handle, 1, mods, (uint)key);
        }

        protected override void WndProc(ref Message m)
        {
            if (m.Msg == 0x0312) act();
            base.WndProc(ref m);
        }
    }
}
