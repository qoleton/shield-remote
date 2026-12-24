using System;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Text;
using System.Linq;
using System.Runtime.InteropServices;
using System.Windows.Forms;

namespace ShieldRemote
{
    /// <summary>The remote that pops up over the tray. The PC keyboard works as the remote while it is open.</summary>
    sealed class Panel : Form
    {
        static readonly Color Bg = Color.FromArgb(28, 28, 32), Card = Color.FromArgb(40, 40, 46), Card2 = Color.FromArgb(56, 56, 64),
            Lit = Color.FromArgb(74, 74, 84), Ink = Color.FromArgb(242, 242, 246), Sub = Color.FromArgb(148, 148, 160), Bad = Color.FromArgb(255, 120, 110);
        const float W = 300, Pad = 16, Inner = W - 2 * Pad;

        sealed class Btn
        {
            public string Id, Glyph, Tip;
            public RectangleF Box;
            public int Code;
            public bool Repeats, Round;
        }

        Color Accent { get { return cfg.AccentColor(); } }
        /// <summary>Black or white, whichever reads better on the accent.</summary>
        Color OnAccent { get { var a = Accent; return a.R * 0.3 + a.G * 0.59 + a.B * 0.11 > 125 ? Color.FromArgb(18, 18, 20) : Color.White; } }
        public event Action SettingsWanted;

        readonly Shield shield;
        readonly Settings cfg;
        readonly float sc;
        readonly Font fTitle, fName, fSmall, fIcon, fIconBig;
        readonly ToolTip tip = new ToolTip { InitialDelay = 400, ReshowDelay = 100 };
        readonly TextBox box;
        readonly List<Btn> buttons = new List<Btn>();
        RectangleF rRing, rOk, rVolume, rBox, rPairCard, rPairGo, rOther;
        RectangleF[] rTvs = new RectangleF[0];
        RectangleF[] rApps = new RectangleF[0];
        string hover, down, flash, tipFor;
        bool okHeld, okDown, pairView;
        readonly Timer fade = new Timer { Interval = 15 }, repeat = new Timer(), hold = new Timer { Interval = 450 }, unflash = new Timer { Interval = 130 };
        public DateTime HiddenAt = DateTime.MinValue;

        public Panel(Shield shield, Settings cfg)
        {
            this.shield = shield;
            this.cfg = cfg;
            FormBorderStyle = FormBorderStyle.None;
            ShowInTaskbar = false;
            TopMost = true;
            StartPosition = FormStartPosition.Manual;
            BackColor = Bg;
            KeyPreview = true;
            Text = "TV Remote";
            SetStyle(ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.UserPaint | ControlStyles.ResizeRedraw, true);
            using (var g = CreateGraphics()) sc = g.DpiX / 96f;

            string text = PickFont("Segoe UI Variable Text", "Segoe UI"), display = PickFont("Segoe UI Variable Display", "Segoe UI"),
                icons = PickFont("Segoe Fluent Icons", "Segoe MDL2 Assets");
            fTitle = new Font(display, 14f, FontStyle.Bold);
            fName = new Font(text, 10f);
            fSmall = new Font(text, 8.5f);
            fIcon = new Font(icons, 11f);
            fIconBig = new Font(icons, 14f);

            box = new TextBox { BorderStyle = BorderStyle.None, BackColor = Card, ForeColor = Ink, Font = fName, TabStop = false };
            box.TextChanged += (s, e) => { if (pairView && box.TextLength == 6) shield.FinishPairing(box.Text); Invalidate(); };
            box.GotFocus += (s, e) => Invalidate();
            box.LostFocus += (s, e) => Invalidate();
            box.HandleCreated += (s, e) => Hint();
            Controls.Add(box);

            fade.Tick += (s, e) => { Opacity = Math.Min(1, Opacity + 0.16); if (Opacity >= 1) fade.Stop(); };
            repeat.Tick += (s, e) => { repeat.Interval = 110; var b = Find(down); if (b != null) shield.Press(b.Code); else repeat.Stop(); };
            hold.Tick += (s, e) => { hold.Stop(); okHeld = true; shield.Hold(Key.Ok); };
            unflash.Tick += (s, e) => { unflash.Stop(); flash = null; Invalidate(); };
            Relayout();
        }

        static string PickFont(string want, string fallback) { using (var f = new Font(want, 10f)) return f.Name == want ? want : fallback; }

        protected override CreateParams CreateParams
        {
            get { var cp = base.CreateParams; cp.ExStyle |= 0x80; return cp; }  // WS_EX_TOOLWINDOW: no Alt-Tab entry.
        }

        [DllImport("dwmapi.dll")]
        static extern int DwmSetWindowAttribute(IntPtr hwnd, int attr, ref int value, int size);
        [DllImport("user32.dll", CharSet = CharSet.Unicode)]
        static extern IntPtr SendMessage(IntPtr hwnd, int msg, IntPtr w, string l);

        protected override void OnHandleCreated(EventArgs e)
        {
            base.OnHandleCreated(e);
            int dark = 1, round = 2, border = 0x003C3836;  // COLORREF is BGR.
            DwmSetWindowAttribute(Handle, 20, ref dark, 4);
            DwmSetWindowAttribute(Handle, 33, ref round, 4);
            DwmSetWindowAttribute(Handle, 34, ref border, 4);
        }

        // ---- Showing ----

        public void ShowNearTray()
        {
            Relayout();
            if (!Visible) { Place(); Opacity = 0; Show(); fade.Start(); }
            Activate();
            ActiveControl = pairView && box.Visible ? box : null;
            shield.Nudge();
            if (string.IsNullOrEmpty(cfg.Host) && shield.Found == null) shield.FindTvs();
        }

        void Place()
        {
            var wa = Screen.FromPoint(Cursor.Position).WorkingArea;
            int m = (int)(12 * sc);
            Location = new Point(wa.Right - Width - m, wa.Bottom - Height - m);
        }

        protected override void OnDeactivate(EventArgs e)
        {
            base.OnDeactivate(e);
            LetGo();
            if (!cfg.KeepOpen) HidePanel();
        }

        public void HidePanel()
        {
            if (!Visible) return;
            LetGo();
            tip.Hide(this);
            if (!pairView) box.Clear();
            if (shield.Pairing == PairStep.Idle) forcePair = false;
            if (!string.IsNullOrEmpty(cfg.Host)) picking = false;
            Hide();
            HiddenAt = DateTime.Now;
        }

        public void OnShieldChanged()
        {
            bool was = pairView, had = box.Visible;
            if (shield.PairError != null && shield.Pairing == PairStep.EnterCode) box.SelectAll();
            Relayout();
            if (pairView && box.Visible && !had && Visible) ActiveControl = box;
            if (was && !pairView) { box.Clear(); ActiveControl = null; }
            Invalidate();
        }

        bool forcePair, picking;
        public void ChooseTv() { picking = true; shield.FindTvs(); }
        public void PairAgain() { forcePair = true; shield.StartPairing(); }

        // ---- Layout ----

        RectangleF R(float x, float y, float w, float h) { return new RectangleF(x * sc, y * sc, w * sc, h * sc); }
        static RectangleF Inflate(RectangleF r, float d) { r.Inflate(d, d); return r; }
        Btn Find(string id) { return id == null ? null : buttons.FirstOrDefault(b => b.Id == id); }

        void Relayout()
        {
            if (shield.Pairing == PairStep.Idle && shield.PairError == null && shield.State != Link.NeedsPairing) forcePair = false;
            pairView = shield.State == Link.NeedsPairing || forcePair || picking;
            if (string.IsNullOrEmpty(cfg.Host)) picking = true;
            buttons.Clear();
            rApps = rTvs = new RectangleF[0];
            rOther = RectangleF.Empty;
            float y = Pad;
            buttons.Add(new Btn { Id = "pin", Glyph = cfg.KeepOpen ? "\uE841" : "\uE718", Tip = cfg.KeepOpen ? "Let it close by itself" : "Keep open", Box = R(W - Pad - (pairView ? 68 : 102), y, 34, 34), Round = true });
            buttons.Add(new Btn { Id = "settings", Glyph = "\uE713", Tip = "Settings", Box = R(W - Pad - (pairView ? 34 : 68), y, 34, 34), Round = true });
            if (!pairView) buttons.Add(new Btn { Id = "power", Glyph = "\uE7E8", Tip = "Power", Code = Key.Power, Box = R(W - Pad - 34, y, 34, 34), Round = true });
            y += 34 + 14;

            if (picking)
            {
                var tvs = Tvs();
                float h = 62 + tvs.Count * 44 + 34;
                rPairCard = R(Pad, y, Inner, h);
                rTvs = tvs.Select((t, i) => R(Pad + 14, y + 58 + i * 44, Inner - 28, 38)).ToArray();
                rOther = R(Pad + 14, y + h - 34, Inner - 28, 24);
                rPairGo = rBox = RectangleF.Empty;
                box.Visible = false;
                y += h + Pad;
            }
            else if (pairView)
            {
                bool code = shield.Pairing == PairStep.EnterCode || shield.Pairing == PairStep.Checking;
                rPairCard = R(Pad, y, Inner, 192);
                rOther = R(Pad + 14, y + 160, Inner - 28, 24);
                rPairGo = code ? RectangleF.Empty : R(Pad + 14, y + 116, Inner - 28, 38);
                rBox = code ? R(Pad + 14, y + 96, Inner - 28, 40) : RectangleF.Empty;
                box.MaxLength = 6;
                box.CharacterCasing = CharacterCasing.Upper;
                box.BackColor = Card2;
                box.Visible = code;
                box.ReadOnly = shield.Pairing == PairStep.Checking;
                y += 192 + Pad;
            }
            else
            {
                rRing = R(W / 2 - 92, y, 184, 184);
                rOk = R(W / 2 - 37, y + 55, 74, 74);
                y += 184 + 14;
                float w3 = (Inner - 16) / 3;
                Row(ref y, w3, new Btn { Id = "back", Glyph = "\uE72B", Tip = "Back (Esc)", Code = Key.Back }, new Btn { Id = "home", Glyph = "\uE80F", Tip = "Home", Code = Key.Home }, new Btn { Id = "menu", Glyph = "\uE700", Tip = "Menu", Code = Key.Menu });
                Row(ref y, w3, new Btn { Id = "prev", Glyph = "\uE892", Tip = "Previous (Ctrl+Left)", Code = Key.Prev }, new Btn { Id = "play", Glyph = "\uE768", Tip = "Play / pause (Space)", Code = Key.PlayPause }, new Btn { Id = "next", Glyph = "\uE893", Tip = "Next (Ctrl+Right)", Code = Key.Next });
                rVolume = R(Pad, y, Inner, 40);
                buttons.Add(new Btn { Id = "vol-", Glyph = "\uE738", Tip = "Quieter (Page Down)", Code = Key.VolDown, Repeats = true, Box = R(Pad, y, 60, 40) });
                buttons.Add(new Btn { Id = "mute", Tip = "Mute", Code = Key.Mute, Box = R(Pad + 60, y, Inner - 120, 40) });
                buttons.Add(new Btn { Id = "vol+", Glyph = "\uE710", Tip = "Louder (Page Up)", Code = Key.VolUp, Repeats = true, Box = R(W - Pad - 60, y, 60, 40) });
                y += 40 + 8;
                rBox = R(Pad, y, Inner, 38);
                box.MaxLength = 500;
                box.CharacterCasing = CharacterCasing.Normal;
                box.BackColor = Card;
                box.ReadOnly = false;
                box.Visible = true;
                y += 38 + 14;
                float w2 = (Inner - 8) / 2;
                rApps = cfg.Apps.Select((a, i) => R(Pad + i % 2 * (w2 + 8), y + i / 2 * 42, w2, 34)).ToArray();
                y += (cfg.Apps.Count + 1) / 2 * 42 - 8 + Pad;
            }
            if (rBox != RectangleF.Empty)
                box.SetBounds((int)(rBox.X + 12 * sc), (int)(rBox.Y + (rBox.Height - box.PreferredHeight) / 2), (int)(rBox.Width - 24 * sc), box.PreferredHeight);
            Hint();

            var size = new Size((int)Math.Ceiling(W * sc), (int)Math.Ceiling(y * sc));
            if (ClientSize != size) { ClientSize = size; if (Visible) Place(); }
        }

        List<Shield.Tv> Tvs() { return (shield.Found ?? new List<Shield.Tv>()).Take(6).ToList(); }

        void Hint() { if (box.IsHandleCreated) SendMessage(box.Handle, 0x1501, (IntPtr)1, pairView ? "Code on the TV" : "Type on the TV, then Enter"); }

        void Row(ref float y, float w, params Btn[] row)
        {
            for (int i = 0; i < row.Length; i++) { row[i].Box = R(Pad + i * (w + 8), y, w, 40); buttons.Add(row[i]); }
            y += 48;
        }

        // ---- Painting ----

        internal static GraphicsPath Round(RectangleF r, float d)
        {
            d = Math.Min(d, Math.Min(r.Width, r.Height) / 2) * 2;
            var p = new GraphicsPath();
            p.AddArc(r.X, r.Y, d, d, 180, 90);
            p.AddArc(r.Right - d, r.Y, d, d, 270, 90);
            p.AddArc(r.Right - d, r.Bottom - d, d, d, 0, 90);
            p.AddArc(r.X, r.Bottom - d, d, d, 90, 90);
            p.CloseFigure();
            return p;
        }

        static void Fill(Graphics g, RectangleF r, Color c, float radius)
        {
            using (var p = Round(r, radius)) using (var b = new SolidBrush(c)) g.FillPath(b, p);
        }

        static void Center(Graphics g, string s, Font f, Color c, RectangleF r)
        {
            using (var b = new SolidBrush(c))
            using (var sf = new StringFormat(StringFormatFlags.NoWrap) { Alignment = StringAlignment.Center, LineAlignment = StringAlignment.Center })
                g.DrawString(s, f, b, r, sf);
        }

        bool Active(string id) { return down == id || flash == id || (id == "ok" && okDown); }

        protected override void OnPaint(PaintEventArgs e)
        {
            var g = e.Graphics;
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.TextRenderingHint = TextRenderingHint.ClearTypeGridFit;
            g.Clear(Bg);
            bool ready = shield.State == Link.Ready;
            var ink = ready ? Ink : Color.FromArgb(105, 105, 116);

            using (var b = new SolidBrush(Ink))
            using (var f = new StringFormat(StringFormatFlags.NoWrap) { Trimming = StringTrimming.EllipsisCharacter })
                g.DrawString(cfg.Name, fTitle, b, new RectangleF(Pad * sc - 2 * sc, Pad * sc - 7 * sc, Find("pin").Box.X - Pad * sc, 28 * sc), f);
            var open = cfg.Apps.FirstOrDefault(a => a.Package == shield.App);
            string status = ready ? (!shield.IsOn ? "Asleep" : open != null ? open.Name : "Connected")
                : picking && string.IsNullOrEmpty(cfg.Host) ? "No TV yet" : pairView ? "Not paired" : shield.State == Link.Connecting ? "Connecting…" : "Offline";
            using (var b = new SolidBrush(ready && shield.IsOn ? Accent : Sub)) g.FillEllipse(b, Pad * sc + 1 * sc, (Pad + 24) * sc, 7 * sc, 7 * sc);
            using (var b = new SolidBrush(Sub)) g.DrawString(status, fSmall, b, (Pad + 12) * sc, (Pad + 19) * sc);

            if (pairView) { if (picking) PaintPicker(g); else PaintPairing(g); PaintButtons(g, Ink); return; }

            // The ring. Its lit quarter is cut out of the same circle.
            using (var b = new SolidBrush(Card)) g.FillEllipse(b, rRing);
            string[] dirs = { "right", "down", "left", "up" }, glyphs = { "\uE76C", "\uE70D", "\uE76B", "\uE70E" };
            for (int i = 0; i < 4; i++)
            {
                bool act = Active(dirs[i]);
                if (act || hover == dirs[i])
                    using (var b = new SolidBrush(act ? Lit : Card2)) g.FillPie(b, rRing.X, rRing.Y, rRing.Width, rRing.Height, i * 90 - 45, 90);
                double a = i * Math.PI / 2;
                float r = 66 * sc, cx = rRing.X + rRing.Width / 2 + (float)Math.Cos(a) * r, cy = rRing.Y + rRing.Height / 2 + (float)Math.Sin(a) * r;
                Center(g, glyphs[i], fIconBig, ink, new RectangleF(cx - 20 * sc, cy - 20 * sc, 40 * sc, 40 * sc));
            }
            using (var b = new SolidBrush(Bg)) g.FillEllipse(b, Inflate(rOk, 5 * sc));
            using (var b = new SolidBrush(Active("ok") ? Accent : hover == "ok" ? Lit : Card2)) g.FillEllipse(b, rOk);
            Center(g, "OK", fName, Active("ok") ? OnAccent : ink, rOk);

            Fill(g, rVolume, Card, 10 * sc);
            PaintButtons(g, ink);
            var m = Find("mute").Box;
            bool level = ready && shield.VolumeMax > 0;
            Center(g, shield.Muted ? "\uE74F" : "\uE767", fIcon, shield.Muted ? Bad : ink, level ? new RectangleF(m.X, m.Y, m.Width / 2, m.Height) : m);
            if (level) Center(g, (int)Math.Round(100.0 * shield.VolumeLevel / shield.VolumeMax) + "%", fName, ink, new RectangleF(m.X + m.Width * 0.38f, m.Y, m.Width * 0.6f, m.Height));

            Fill(g, rBox, Card, 10 * sc);
            if (box.Focused) using (var p = Round(rBox, 10 * sc)) using (var pen = new Pen(Accent, 1.4f * sc)) g.DrawPath(pen, p);

            for (int i = 0; i < rApps.Length; i++)
            {
                string id = "app" + i;
                bool here = ready && cfg.Apps[i] == open;
                Fill(g, rApps[i], Active(id) ? Lit : hover == id || here ? Card2 : Card, 10 * sc);
                var c = Settings.Parse(cfg.Apps[i].Color, Sub);
                using (var b = new SolidBrush(ready ? c : Color.FromArgb(90, c))) g.FillEllipse(b, rApps[i].X + 12 * sc, rApps[i].Y + 12.5f * sc, 9 * sc, 9 * sc);
                using (var b = new SolidBrush(ink))
                using (var f = new StringFormat(StringFormatFlags.NoWrap) { LineAlignment = StringAlignment.Center, Trimming = StringTrimming.EllipsisCharacter })
                    g.DrawString(cfg.Apps[i].Name, fName, b, new RectangleF(rApps[i].X + 27 * sc, rApps[i].Y, rApps[i].Width - 30 * sc, rApps[i].Height), f);
            }
        }

        void PaintButtons(Graphics g, Color ink)
        {
            foreach (var b in buttons)
            {
                bool act = Active(b.Id), hot = hover == b.Id, inBar = b.Id.StartsWith("vol") || b.Id == "mute";
                Color? c = act ? Lit : hot ? Card2 : b.Round || inBar ? (Color?)null : Card;
                if (c != null) Fill(g, b.Box, c.Value, b.Round ? 99 * sc : 10 * sc);
                if (b.Glyph != null) Center(g, b.Glyph, fIcon, b.Id == "pin" ? (cfg.KeepOpen ? Accent : Sub) : b.Id == "settings" ? Sub : ink, b.Box);
            }
        }

        void PaintPicker(Graphics g)
        {
            Fill(g, rPairCard, Card, 14 * sc);
            float x = rPairCard.X + 14 * sc;
            using (var b = new SolidBrush(Ink)) g.DrawString("Which TV is yours?", fName, b, x, rPairCard.Y + 12 * sc);
            string say = shield.Finding ? "Looking on your network…" : rTvs.Length == 0 ? "None found. Is it on, and on this Wi-Fi?" : "Pick one to pair with.";
            using (var b = new SolidBrush(Sub)) g.DrawString(say, fSmall, b, x, rPairCard.Y + 34 * sc);
            var tvs = Tvs();
            for (int i = 0; i < rTvs.Length && i < tvs.Count; i++)
            {
                Fill(g, rTvs[i], hover == "tv" + i ? Lit : Card2, 10 * sc);
                using (var f = new StringFormat(StringFormatFlags.NoWrap) { LineAlignment = StringAlignment.Center, Trimming = StringTrimming.EllipsisCharacter })
                {
                    using (var b = new SolidBrush(Ink)) g.DrawString(tvs[i].Name, fName, b, new RectangleF(rTvs[i].X + 10 * sc, rTvs[i].Y, rTvs[i].Width - 104 * sc, rTvs[i].Height), f);
                    f.Alignment = StringAlignment.Far;
                    using (var b = new SolidBrush(Sub)) g.DrawString(tvs[i].Host, fSmall, b, new RectangleF(rTvs[i].Right - 104 * sc, rTvs[i].Y, 96 * sc, rTvs[i].Height), f);
                }
            }
            if (!shield.Finding) Center(g, "Look again", fSmall, hover == "other" ? Ink : Sub, rOther);
        }

        void PaintPairing(Graphics g)
        {
            Fill(g, rPairCard, Card, 14 * sc);
            bool code = rBox != RectangleF.Empty;
            var t = new RectangleF(rPairCard.X + 14 * sc, rPairCard.Y + 12 * sc, rPairCard.Width - 28 * sc, 24 * sc);
            using (var b = new SolidBrush(Ink)) g.DrawString(code ? "Type the code from the TV" : "Pair with your TV", fName, b, t);
            string say = shield.PairError ?? (shield.Pairing == PairStep.Checking ? "Checking…" : code ? "It has 6 letters and numbers." : "Turn on the TV. It will show a code to type here. You only do this once.");
            using (var b = new SolidBrush(shield.PairError != null ? Bad : Sub)) g.DrawString(say, fSmall, b, new RectangleF(t.X, t.Y + 26 * sc, t.Width, 60 * sc));
            if (code)
            {
                Fill(g, rBox, Card2, 10 * sc);
                if (box.Focused) using (var p = Round(rBox, 10 * sc)) using (var pen = new Pen(Accent, 1.4f * sc)) g.DrawPath(pen, p);
            }
            else
            {
                bool asking = shield.Pairing == PairStep.Asking;
                Fill(g, rPairGo, asking ? Card2 : hover == "pair" ? ControlPaint.Light(Accent, 0.3f) : Accent, 10 * sc);
                Center(g, asking ? "Asking the TV…" : "Show code on TV", fName, asking ? Sub : OnAccent, rPairGo);
            }
            Center(g, "Use another TV", fSmall, hover == "other" ? Ink : Sub, rOther);
        }

        // ---- Mouse ----

        string Hit(PointF p)
        {
            var b = buttons.FirstOrDefault(x => x.Box.Contains(p));
            if (b != null) return b.Id;
            if (rOther.Contains(p)) return "other";
            for (int i = 0; i < rTvs.Length; i++) if (rTvs[i].Contains(p)) return "tv" + i;
            if (pairView) return rPairGo.Contains(p) ? "pair" : null;
            float dx = p.X - (rRing.X + rRing.Width / 2), dy = p.Y - (rRing.Y + rRing.Height / 2);
            double d = Math.Sqrt(dx * dx + dy * dy);
            if (d <= rOk.Width / 2 + 3 * sc) return "ok";
            if (d <= rRing.Width / 2) return Math.Abs(dx) > Math.Abs(dy) ? (dx > 0 ? "right" : "left") : (dy > 0 ? "down" : "up");
            for (int i = 0; i < rApps.Length; i++) if (rApps[i].Contains(p)) return "app" + i;
            return null;
        }

        static int Arrow(string id) { return id == "up" ? Key.Up : id == "down" ? Key.Down : id == "left" ? Key.Left : id == "right" ? Key.Right : 0; }

        protected override void OnMouseMove(MouseEventArgs e)
        {
            base.OnMouseMove(e);
            string h = Hit(e.Location);
            if (h == hover) return;
            hover = h;
            var b = Find(h);
            if (b != null && b.Tip != null) { if (tipFor != h) tip.SetToolTip(this, b.Tip); } else tip.SetToolTip(this, null);
            tipFor = h;
            Invalidate();
        }

        protected override void OnMouseLeave(EventArgs e) { base.OnMouseLeave(e); hover = null; Invalidate(); }

        protected override void OnMouseDown(MouseEventArgs e)
        {
            base.OnMouseDown(e);
            if (e.Button != MouseButtons.Left) return;
            if (!pairView) ActiveControl = null;  // The keyboard goes back to being the remote.
            string h = Hit(e.Location);
            if (h == null) return;
            if (h == "pin")
            {
                cfg.KeepOpen = !cfg.KeepOpen;
                cfg.Save();
                Relayout();
            }
            else if (h == "settings") { if (SettingsWanted != null) SettingsWanted(); return; }
            else if (h == "other") ChooseTv();
            else if (h.StartsWith("tv"))
            {
                var tv = Tvs()[int.Parse(h.Substring(2))];
                picking = false;
                if (tv.Host != cfg.Host || !cfg.Paired) { shield.Use(tv); shield.StartPairing(); } else OnShieldChanged();
            }
            else if (h == "pair") shield.StartPairing();
            else if (h == "ok") OkDown();
            else if (h.StartsWith("app")) { down = h; shield.Open(cfg.Apps[int.Parse(h.Substring(3))].Package); }
            else
            {
                down = h;
                int arrow = Arrow(h);
                var b = Find(h);
                shield.Press(arrow != 0 ? arrow : b.Code);
                if (arrow != 0 || b.Repeats) { repeat.Interval = 400; repeat.Start(); }
            }
            Invalidate();
        }

        protected override void OnMouseUp(MouseEventArgs e) { base.OnMouseUp(e); LetGo(); }

        protected override void OnMouseWheel(MouseEventArgs e)
        {
            base.OnMouseWheel(e);
            if (!pairView && rVolume.Contains(e.Location)) shield.Press(e.Delta > 0 ? Key.VolUp : Key.VolDown);
        }

        void OkDown()
        {
            if (okDown) return;
            okDown = true;
            okHeld = false;
            hold.Start();
        }

        /// <summary>A quick OK is a press; a long one is a real hold, for the menus that need it.</summary>
        void OkUp()
        {
            if (!okDown) return;
            hold.Stop();
            okDown = false;
            if (okHeld) shield.Release(Key.Ok); else shield.Press(Key.Ok);
        }

        void LetGo()
        {
            repeat.Stop();
            OkUp();
            down = null;
            Invalidate();
        }

        // ---- Keyboard ----

        void Tap(string id, int code) { shield.Press(code); flash = id; unflash.Stop(); unflash.Start(); Invalidate(); }

        protected override bool ProcessCmdKey(ref Message msg, Keys k)
        {
            if (pairView)
            {
                if (k == Keys.Escape) { HidePanel(); return true; }
                if (k == Keys.Enter && rPairGo != RectangleF.Empty) { shield.StartPairing(); return true; }
                return base.ProcessCmdKey(ref msg, k);
            }
            bool typing = box.Focused;
            switch (k)
            {
                case Keys.Up: Tap("up", Key.Up); return true;
                case Keys.Down: Tap("down", Key.Down); return true;
                case Keys.PageUp: Tap("vol+", Key.VolUp); return true;
                case Keys.PageDown: Tap("vol-", Key.VolDown); return true;
                case Keys.Tab: ActiveControl = typing ? null : box; return true;
            }
            if (typing)
            {
                if (k == Keys.Enter)
                {
                    if (shield.State != Link.Ready) return true;
                    if (box.TextLength > 0) { shield.Type(box.Text); box.Clear(); } else shield.Press(Key.Enter);
                    return true;
                }
                if (k == Keys.Escape) { box.Clear(); ActiveControl = null; return true; }
                if (k == Keys.Back && box.TextLength == 0) { shield.Press(Key.Del); return true; }
                return base.ProcessCmdKey(ref msg, k);
            }
            switch (k)
            {
                case Keys.Left: Tap("left", Key.Left); return true;
                case Keys.Right: Tap("right", Key.Right); return true;
                case Keys.Enter: OkDown(); Invalidate(); return true;
                case Keys.Escape: case Keys.Back: case Keys.BrowserBack: Tap("back", Key.Back); return true;
                case Keys.Home: Tap("home", Key.Home); return true;
                case Keys.Space: Tap("play", Key.PlayPause); return true;
                case Keys.Control | Keys.Left: Tap("prev", Key.Prev); return true;
                case Keys.Control | Keys.Right: Tap("next", Key.Next); return true;
            }
            return base.ProcessCmdKey(ref msg, k);
        }

        protected override void OnKeyUp(KeyEventArgs e)
        {
            base.OnKeyUp(e);
            if (e.KeyCode == Keys.Enter) { OkUp(); Invalidate(); }
        }

        /// <summary>Just start typing: letters go to the text box.</summary>
        protected override void OnKeyPress(KeyPressEventArgs e)
        {
            if (!pairView && !box.Focused && !char.IsControl(e.KeyChar))
            {
                box.Text += e.KeyChar;
                ActiveControl = box;
                box.SelectionStart = box.TextLength;
                box.SelectionLength = 0;
                e.Handled = true;
            }
            base.OnKeyPress(e);
        }
    }
}
