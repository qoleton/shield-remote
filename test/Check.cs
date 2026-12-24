// Runs the app's own connection code and panel against test/fake_shield.py. Build and run with test/run.sh.
using System;
using System.Drawing;
using System.IO;
using System.Linq;
using System.Security.Cryptography.X509Certificates;
using System.Threading;
using System.Windows.Forms;

namespace ShieldRemote
{
    static class Check
    {
        static int failed;
        static void That(string what, bool ok) { Console.WriteLine((ok ? "ok    " : "FAIL  ") + what); if (!ok) failed++; }
        static bool Wait(Func<bool> f, int ms = 6000) { for (int t = 0; t < ms; t += 20) { if (f()) return true; Thread.Sleep(20); } return f(); }

        static void Shot(Panel p, string file)
        {
            p.OnShieldChanged();
            using (var b = new Bitmap(p.Width, p.Height)) { p.DrawToBitmap(b, new Rectangle(0, 0, p.Width, p.Height)); b.Save(file); }
        }

        [STAThread]
        static int Main(string[] a)
        {
            string dir = a[0];
            var cfg = Settings.Load(dir);
            if (a[1] == "cert") { File.WriteAllBytes(Path.Combine(dir, "client.der"), cfg.Identity().Export(X509ContentType.Cert)); return 0; }
            if (a[1] == "scan")  // Look around the real network. Pairs with nothing.
            {
                var real = new Shield(cfg, 6466, 6467);
                real.FindTvs();
                Wait(() => !real.Finding, 15000);
                foreach (var f in real.Found) Console.WriteLine(f.Name + " | " + f.Host + " | mac " + (f.Mac != null));
                using (var look = new Panel(real, cfg)) Shot(look, Path.Combine(dir, "7-found.png"));
                return 0;
            }
            That("a new setup has no TV and its own apps", cfg.Host == null && cfg.Apps.Count == 6);
            That("reads a TV's name", Shield.NameIn("OID.2.5.4.46=mdarcy/mdarcy/SHIELD Android TV, CN=atvremote/00") == "SHIELD Android TV" && Shield.NameIn("CN=x") == null);
            var s = new Shield(cfg, 16466, 16467);
            var p = new Panel(s, cfg);
            Shot(p, Path.Combine(dir, "0-pick.png"));
            var tv = s.Look(System.Net.IPAddress.Loopback);
            That("finds the TV's name over the network", tv.Name == "Fake TV");
            s.Use(tv);
            That("takes the picked TV", cfg.Host == "127.0.0.1" && cfg.Name == "Fake TV" && !cfg.Paired);
            p.HidePanel();
            using (var p1 = new Panel(s, cfg)) Shot(p1, Path.Combine(dir, "1-unpaired.png"));
            p = new Panel(s, cfg);
            s.Start();
            That("starts unpaired", Wait(() => s.State == Link.NeedsPairing));
            s.StartPairing();
            That("asks for the code", Wait(() => s.Pairing == PairStep.EnterCode));
            Shot(p, Path.Combine(dir, "2-code.png"));
            string code = File.ReadAllText(Path.Combine(dir, "code.txt"));
            s.FinishPairing((code[0] == '0' ? "1" : "0") + code.Substring(1));
            That("a wrong code can be corrected", Wait(() => s.PairError != null && s.Pairing == PairStep.EnterCode));
            s.FinishPairing(code);
            That("pairs and connects", Wait(() => s.State == Link.Ready));
            That("knows the TV is on", s.IsOn);
            That("shows the open app", Wait(() => s.App == "com.spotify.tv.android"));
            That("shows the volume", Wait(() => s.VolumeMax == 100 && s.VolumeLevel == 40));
            That("remembers it on disk", Settings.Load(dir).Paired && Settings.Load(dir).Pin != null);
            Shot(p, Path.Combine(dir, "3-ready.png"));
            s.Press(Key.Up); s.Hold(Key.Ok); s.Release(Key.Ok); s.Type("héllo"); s.Open("com.stremio.one");
            Thread.Sleep(300);
            s.Press(Key.Power);  // The fake TV hangs up on Power.
            That("notices a lost connection", Wait(() => s.State == Link.Offline));
            Shot(p, Path.Combine(dir, "4-offline.png"));
            That("comes back by itself", Wait(() => s.State == Link.Ready, 9000));
            Thread.Sleep(6000);
            That("stays connected through pings", s.State == Link.Ready);
            s.Stop();

            cfg.Name = "Living room"; cfg.Accent = "#FF5FA2"; cfg.Hotkey = ""; cfg.Apps.Clear(); cfg.Save();
            var again = Settings.Load(dir);
            That("keeps personal settings, even none", again.Name == "Living room" && again.Accent == "#FF5FA2" && again.Hotkey == "" && again.Apps.Count == 0);
            cfg.Apps.AddRange(Settings.Presets.Skip(6).Take(7));
            using (var q = new Panel(s, cfg)) Shot(q, Path.Combine(dir, "5-custom.png"));
            using (var f = new SettingsForm(cfg, "com.netflix.ninja", false))
            using (var b = new Bitmap(f.Width, f.Height))
            {
                f.StartPosition = FormStartPosition.Manual; f.Location = new Point(-5000, -5000); f.ShowInTaskbar = false; f.Show();
                f.DrawToBitmap(b, new Rectangle(0, 0, f.Width, f.Height)); b.Save(Path.Combine(dir, "6-settings.png"));
            }

            var other = Settings.Load(dir);
            other.Host = "127.0.0.1";
            other.Pin = "00";
            var s2 = new Shield(other, 16466, 16467);
            s2.Start();
            Thread.Sleep(1500);
            That("refuses a device that isn't the paired one", s2.State != Link.Ready);
            s2.Stop();
            Console.WriteLine(failed == 0 ? "ALL PASSED" : failed + " FAILED");
            return failed == 0 ? 0 : 1;
        }
    }
}
