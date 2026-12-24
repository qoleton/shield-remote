using System;
using System.Collections.Generic;
using System.Drawing;
using System.IO;
using System.Linq;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Web.Script.Serialization;

namespace ShieldRemote
{
    public sealed class AppLink
    {
        public string Name { get; set; }
        public string Package { get; set; }
        public string Color { get; set; }
        public AppLink Copy() { return new AppLink { Name = Name, Package = Package, Color = Color }; }
        public override string ToString() { return Name; }
    }

    /// <summary>%APPDATA%\ShieldRemote\settings.json, plus this PC's identity for the Shield (identity.bin, readable only by this Windows user).</summary>
    public sealed class Settings
    {
        /// <summary>Shown at the top of the remote.</summary>
        public string Name { get; set; }
        public string Accent { get; set; }
        public string Host { get; set; }
        /// <summary>Used to find the Shield again when the router gives it another address.</summary>
        public string Mac { get; set; }
        public bool Paired { get; set; }
        /// <summary>Fingerprint of the Shield, so another device at its address is not trusted.</summary>
        public string Pin { get; set; }
        public string Hotkey { get; set; }
        public bool KeepOpen { get; set; }
        public List<AppLink> Apps { get; set; }

        string dir;

        static AppLink A(string name, string package, string color) { return new AppLink { Name = name, Package = package, Color = color }; }

        /// <summary>Offered in Settings. A new setup starts with the first six.</summary>
        public static readonly AppLink[] Presets =
        {
            A("YouTube", "com.google.android.youtube.tv", "#FF3344"), A("Netflix", "com.netflix.ninja", "#E50914"),
            A("Spotify", "com.spotify.tv.android", "#1DB954"), A("Prime Video", "com.amazon.amazonvideo.livingroom", "#1FA2FF"),
            A("Disney+", "com.disney.disneyplus", "#3D6BFF"), A("Plex", "com.plexapp.android", "#E5A00D"),
            A("YouTube TV", "com.google.android.youtube.tvunplugged", "#FF3344"), A("Hulu", "com.hulu.livingroomplus", "#1CE783"),
            A("HBO Max", "com.wbd.stream", "#8A5CFF"), A("Crunchyroll", "com.crunchyroll.crunchyroid", "#F47521"),
            A("Stremio", "com.stremio.one", "#8A6BFF"), A("Jellyfin", "org.jellyfin.androidtv", "#00A4DC"),
            A("Kodi", "org.xbmc.kodi", "#17B2E7"), A("Twitch", "tv.twitch.android.app", "#9146FF"),
            A("Tubi", "com.tubitv", "#A55CFF"), A("VLC", "org.videolan.vlc", "#FF8800"),
            A("GeForce NOW", "com.nvidia.geforcenow", "#76B900"), A("Steam Link", "com.valvesoftware.steamlink", "#4C8BF5"),
            A("Moonlight", "com.limelight", "#9AA4B2"),
        };

        public static Color Parse(string color, Color otherwise)
        {
            try { return string.IsNullOrEmpty(color) ? otherwise : ColorTranslator.FromHtml(color); } catch (Exception) { return otherwise; }
        }
        public static string Hex(Color c) { return "#" + c.R.ToString("X2") + c.G.ToString("X2") + c.B.ToString("X2"); }
        public Color AccentColor() { return Parse(Accent, Color.FromArgb(118, 185, 0)); }

        /// <summary>Another TV: it has to be paired from scratch.</summary>
        public void UseTv(string host, string mac, string name)
        {
            Host = host;
            Mac = mac;
            Pin = null;
            Paired = false;
            if (!string.IsNullOrWhiteSpace(name)) Name = name;
            Save();
        }

        public static Settings Load(string dir)
        {
            Settings s = null;
            Directory.CreateDirectory(dir);
            string file = Path.Combine(dir, "settings.json");
            try { if (File.Exists(file)) s = new JavaScriptSerializer().Deserialize<Settings>(File.ReadAllText(file)); }
            catch (Exception) { try { File.Copy(file, file + ".bad", true); } catch (IOException) { } }
            if (s == null) s = new Settings();
            s.dir = dir;
            if (string.IsNullOrWhiteSpace(s.Name)) s.Name = "TV Remote";
            if (string.IsNullOrEmpty(s.Accent)) s.Accent = "#76B900";
            if (s.Hotkey == null) s.Hotkey = "Ctrl+Alt+R";  // Empty means no shortcut.
            if (s.Apps == null) s.Apps = Presets.Take(6).Select(a => a.Copy()).ToList();
            return s;
        }

        public void Save()
        {
            lock (this)
            {
                string file = Path.Combine(dir, "settings.json"), tmp = file + ".tmp";
                File.WriteAllText(tmp, new JavaScriptSerializer().Serialize(this));
                if (File.Exists(file)) File.Replace(tmp, file, null); else File.Move(tmp, file);
            }
        }

        /// <summary>The certificate the Shield remembers this PC by. Made once.</summary>
        public X509Certificate2 Identity()
        {
            string file = Path.Combine(dir, "identity.bin");
            if (File.Exists(file))
            {
                try { return Open(ProtectedData.Unprotect(File.ReadAllBytes(file), null, DataProtectionScope.CurrentUser)); }
                catch (CryptographicException) { File.Copy(file, file + ".bad", true); Paired = false; }
            }
            using (var rsa = new RSACng(2048))  // RSA.Create() here ignores KeySize and makes a weak 1024-bit key.
            {
                var req = new CertificateRequest("CN=ShieldRemote", rsa, HashAlgorithmName.SHA256, RSASignaturePadding.Pkcs1);
                // The same fields the known-good Android TV remotes send.
                req.CertificateExtensions.Add(new X509BasicConstraintsExtension(true, true, 0, false));
                var names = new SubjectAlternativeNameBuilder();
                names.AddDnsName("ShieldRemote");
                req.CertificateExtensions.Add(names.Build());
                using (var made = req.CreateSelfSigned(DateTimeOffset.UtcNow.AddDays(-2), DateTimeOffset.UtcNow.AddYears(20)))
                {
                    var pfx = made.Export(X509ContentType.Pfx, "");
                    File.WriteAllBytes(file, ProtectedData.Protect(pfx, null, DataProtectionScope.CurrentUser));
                    return Open(pfx);
                }
            }
        }

        // Windows' TLS needs a key it can load by itself, so the certificate goes through a PFX.
        static X509Certificate2 Open(byte[] pfx) { return new X509Certificate2(pfx, "", X509KeyStorageFlags.UserKeySet); }
    }
}
