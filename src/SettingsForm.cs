using System;
using System.Collections.Generic;
using System.Drawing;
using System.Linq;
using System.Net;
using System.Runtime.InteropServices;
using System.Windows.Forms;

namespace ShieldRemote
{
    /// <summary>Dark versions of the plain Windows controls, laid out by hand.</summary>
    abstract class DarkForm : Form
    {
        protected static readonly Color Bg = Color.FromArgb(28, 28, 32), Card = Color.FromArgb(48, 48, 55), Ink = Color.FromArgb(242, 242, 246), Sub = Color.FromArgb(160, 160, 172);
        readonly float sc;

        protected DarkForm(string title, int w, int h)
        {
            using (var g = CreateGraphics()) sc = g.DpiX / 96f;
            Text = title;
            BackColor = Bg;
            ForeColor = Ink;
            Font = new Font("Segoe UI", 9.5f);
            AutoScaleMode = AutoScaleMode.None;
            FormBorderStyle = FormBorderStyle.FixedDialog;
            MaximizeBox = MinimizeBox = ShowIcon = false;
            StartPosition = FormStartPosition.CenterScreen;
            ClientSize = new Size(S(w), S(h));
        }

        [DllImport("dwmapi.dll")]
        static extern int DwmSetWindowAttribute(IntPtr hwnd, int attr, ref int value, int size);
        protected override void OnHandleCreated(EventArgs e) { base.OnHandleCreated(e); int dark = 1; DwmSetWindowAttribute(Handle, 20, ref dark, 4); }

        protected int S(int v) { return (int)Math.Round(v * sc); }
        protected T Put<T>(T c, int x, int y, int w, int h) where T : Control { c.SetBounds(S(x), S(y), S(w), S(h)); Controls.Add(c); return c; }
        protected Label Say(string text, int x, int y, int w) { return Put(new Label { Text = text, ForeColor = Sub }, x, y, w, 20); }
        protected TextBox Field(string text, int x, int y, int w) { return Put(new TextBox { Text = text, BackColor = Card, ForeColor = Ink, BorderStyle = BorderStyle.FixedSingle }, x, y, w, 26); }
        protected Button Push(string text, int x, int y, int w, Action act)
        {
            var b = new Button { Text = text, BackColor = Card, ForeColor = Ink, FlatStyle = FlatStyle.Flat };
            b.FlatAppearance.BorderColor = Color.FromArgb(78, 78, 88);
            if (act != null) b.Click += (s, e) => act();
            return Put(b, x, y, w, 28);
        }
        protected Button Swatch(Color start, int x, int y)
        {
            Button b = null;
            b = Push("", x, y, 60, () =>
            {
                using (var d = new ColorDialog { Color = b.BackColor, FullOpen = true })
                    if (d.ShowDialog(this) == DialogResult.OK) b.BackColor = d.Color;
            });
            b.BackColor = start;
            return b;
        }
        protected void Complain(string what) { MessageBox.Show(this, what, Text, MessageBoxButtons.OK, MessageBoxIcon.Information); }
    }

    sealed class SettingsForm : DarkForm
    {
        readonly Settings cfg;
        readonly TextBox name, host, hotkey;
        readonly Button accent;
        readonly CheckBox startup;
        readonly ListBox list;
        public bool WantStartup { get { return startup.Checked; } }

        /// <param name="openApp">Package of the app on the TV right now, so it can be added without knowing its name.</param>
        public SettingsForm(Settings cfg, string openApp, bool startsWithWindows) : base("Remote settings", 400, 520)
        {
            this.cfg = cfg;
            Say("Name", 16, 20, 100);
            name = Field(cfg.Name, 130, 17, 254);
            name.MaxLength = 40;
            Say("Color", 16, 56, 100);
            accent = Swatch(cfg.AccentColor(), 130, 52);
            Say("Shortcut", 16, 92, 100);
            hotkey = Field(cfg.Hotkey, 130, 89, 150);
            hotkey.ReadOnly = true;
            hotkey.KeyDown += (s, e) => { e.SuppressKeyPress = true; hotkey.Text = Combo(e) ?? hotkey.Text; };
            Say("Backspace: none", 288, 92, 104);
            Say("TV address", 16, 128, 100);
            host = Field(cfg.Host ?? "", 130, 125, 150);
            startup = Put(new CheckBox { Text = "Start with Windows", Checked = startsWithWindows }, 130, 156, 250, 24);

            Say("App buttons", 16, 196, 200);
            list = Put(new ListBox { BackColor = Card, ForeColor = Ink, BorderStyle = BorderStyle.FixedSingle, DrawMode = DrawMode.OwnerDrawFixed, ItemHeight = S(28), IntegralHeight = false }, 16, 220, 264, 240);
            foreach (var a in cfg.Apps) list.Items.Add(a.Copy());
            list.DrawItem += DrawApp;
            list.DoubleClick += (s, e) => EditApp();
            Button add = null;
            add = Push("Add…", 292, 220, 92, () => AddMenu(openApp).Show(add, 0, add.Height));
            Push("Edit…", 292, 254, 92, EditApp);
            Push("Up", 292, 288, 92, () => MoveApp(-1));
            Push("Down", 292, 322, 92, () => MoveApp(1));
            Push("Remove", 292, 356, 92, () => { int i = list.SelectedIndex; if (i < 0) return; list.Items.RemoveAt(i); list.SelectedIndex = Math.Min(i, list.Items.Count - 1); });

            AcceptButton = Push("Save", 196, 476, 92, Save);
            CancelButton = Push("Cancel", 292, 476, 92, Close);
        }

        /// <summary>The shortcut being pressed, "" for none, or null while it isn't one yet.</summary>
        static string Combo(KeyEventArgs e)
        {
            var k = e.KeyCode;
            if (e.Modifiers == Keys.None && (k == Keys.Back || k == Keys.Delete)) return "";
            if (k == Keys.ControlKey || k == Keys.Menu || k == Keys.ShiftKey || k == Keys.LWin || k == Keys.RWin) return null;
            bool alone = k >= Keys.F1 && k <= Keys.F24;
            if (!alone && !e.Control && !e.Alt) return null;  // A plain letter would stop working everywhere else.
            return (e.Control ? "Ctrl+" : "") + (e.Alt ? "Alt+" : "") + (e.Shift ? "Shift+" : "") + k;
        }

        protected override bool ProcessCmdKey(ref Message msg, Keys k)
        {
            // Let the shortcut box have combinations the window would use itself.
            if (hotkey.Focused && (k & Keys.Modifiers) != 0 && (k & Keys.KeyCode) != Keys.Tab) return false;
            return base.ProcessCmdKey(ref msg, k);
        }

        void DrawApp(object o, DrawItemEventArgs e)
        {
            if (e.Index < 0) return;
            var a = (AppLink)list.Items[e.Index];
            using (var b = new SolidBrush((e.State & DrawItemState.Selected) != 0 ? Color.FromArgb(78, 78, 90) : Card)) e.Graphics.FillRectangle(b, e.Bounds);
            e.Graphics.SmoothingMode = System.Drawing.Drawing2D.SmoothingMode.AntiAlias;
            using (var b = new SolidBrush(Settings.Parse(a.Color, Sub))) e.Graphics.FillEllipse(b, e.Bounds.X + S(10), e.Bounds.Y + S(9), S(10), S(10));
            TextRenderer.DrawText(e.Graphics, a.Name, Font, new Rectangle(e.Bounds.X + S(28), e.Bounds.Y, e.Bounds.Width - S(30), e.Bounds.Height), Ink, TextFormatFlags.VerticalCenter | TextFormatFlags.EndEllipsis | TextFormatFlags.NoPrefix);
        }

        IEnumerable<AppLink> Items() { return list.Items.Cast<AppLink>(); }

        ContextMenuStrip AddMenu(string openApp)
        {
            var m = new ContextMenuStrip();
            var known = Settings.Presets.FirstOrDefault(p => p.Package == openApp);
            if (!string.IsNullOrEmpty(openApp) && Items().All(a => a.Package != openApp))
                m.Items.Add("Open on the TV now: " + (known != null ? known.Name : openApp), null, (s, e) => Add(known ?? new AppLink { Name = "", Package = openApp, Color = "#9AA4B2" }, known == null));
            m.Items.Add("Another app…", null, (s, e) => Add(new AppLink { Name = "", Package = "", Color = "#9AA4B2" }, true));
            m.Items.Add(new ToolStripSeparator());
            foreach (var p in Settings.Presets.Where(p => Items().All(a => a.Package != p.Package)))
            {
                var app = p;
                m.Items.Add(p.Name, null, (s, e) => Add(app, false));
            }
            return m;
        }

        void Add(AppLink a, bool ask)
        {
            a = a.Copy();
            if (ask) using (var d = new AppForm(a)) if (d.ShowDialog(this) != DialogResult.OK) return;
            list.SelectedIndex = list.Items.Add(a);
        }

        void EditApp()
        {
            var a = list.SelectedItem as AppLink;
            if (a == null) return;
            using (var d = new AppForm(a)) d.ShowDialog(this);
            list.Invalidate();
        }

        void MoveApp(int by)
        {
            int i = list.SelectedIndex, to = i + by;
            if (i < 0 || to < 0 || to >= list.Items.Count) return;
            var a = list.Items[i];
            list.Items.RemoveAt(i);
            list.Items.Insert(to, a);
            list.SelectedIndex = to;
        }

        void Save()
        {
            string at = host.Text.Trim();
            IPAddress ip;
            if (at != "" && !(at.Split('.').Length == 4 && IPAddress.TryParse(at, out ip))) { Complain("The TV address should look like 192.168.1.20. Leave it empty to look for the TV."); return; }
            if (name.Text.Trim() != "") cfg.Name = name.Text.Trim();
            cfg.Accent = Settings.Hex(accent.BackColor);
            cfg.Hotkey = hotkey.Text;
            cfg.Apps = Items().ToList();
            if (at != (cfg.Host ?? "")) cfg.UseTv(at, null, null); else cfg.Save();
            DialogResult = DialogResult.OK;
            Close();
        }
    }

    sealed class AppForm : DarkForm
    {
        public AppForm(AppLink a) : base("App button", 400, 190)
        {
            Say("Name", 16, 20, 100);
            var name = Field(a.Name, 130, 17, 254);
            Say("Package", 16, 56, 100);
            var package = Field(a.Package, 130, 53, 254);
            Say("Color", 16, 92, 100);
            var color = Swatch(Settings.Parse(a.Color, Sub), 130, 88);
            AcceptButton = Push("OK", 196, 146, 92, () =>
            {
                if (name.Text.Trim() == "" || !System.Text.RegularExpressions.Regex.IsMatch(package.Text.Trim(), @"^\w+(\.\w+)+$")) { Complain("Give it a name and the app's package, like com.netflix.ninja. It is in the app's Play Store link, after id="); return; }
                a.Name = name.Text.Trim();
                a.Package = package.Text.Trim();
                a.Color = Settings.Hex(color.BackColor);
                DialogResult = DialogResult.OK;
            });
            CancelButton = Push("Cancel", 292, 146, 92, () => DialogResult = DialogResult.Cancel);
        }
    }
}
