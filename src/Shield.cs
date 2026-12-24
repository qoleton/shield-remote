using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Security;
using System.Net.Sockets;
using System.Runtime.InteropServices;
using System.Security.Authentication;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;

namespace ShieldRemote
{
    enum Link { Connecting, Offline, NeedsPairing, Ready }
    enum PairStep { Idle, Asking, EnterCode, Checking }

    static class Key
    {
        public const int Home = 3, Back = 4, Up = 19, Down = 20, Left = 21, Right = 22, Ok = 23, VolUp = 24, VolDown = 25, Power = 26,
            Enter = 66, Del = 67, Menu = 82, PlayPause = 85, Next = 87, Prev = 88, Mute = 164;
    }

    /// <summary>Talks to the Shield the way Google's phone remote does (Android TV Remote v2): TLS on 6466, pairing on 6467.</summary>
    sealed class Shield
    {
        const int Ping = 1, Keys = 2, Ime = 4, PowerState = 32, Volume = 64, AppLinks = 512;
        const int Short = 3, HoldStart = 1, HoldEnd = 2;

        readonly Settings cfg;
        readonly X509Certificate2 me;
        readonly int port, pairPort;
        readonly AutoResetEvent wake = new AutoResetEvent(false);
        volatile BlockingCollection<byte[]> outbox;
        volatile bool quit;
        TcpClient live;
        int imeCounter, fieldCounter, features;
        DateTime lastSearch = DateTime.MinValue;

        public event Action Changed;
        public Link State { get; private set; }
        public bool IsOn { get; private set; }
        public string App { get; private set; }
        public int VolumeLevel { get; private set; }
        public int VolumeMax { get; private set; }
        public bool Muted { get; private set; }
        public PairStep Pairing { get; private set; }
        public string PairError { get; private set; }

        public Shield(Settings cfg, int port, int pairPort)
        {
            this.cfg = cfg;
            this.port = port;
            this.pairPort = pairPort;
            me = cfg.Identity();
            State = cfg.Paired ? Link.Connecting : Link.NeedsPairing;
        }

        public void Start() { new Thread(Loop) { IsBackground = true, Name = "Shield" }.Start(); }
        public void Stop() { quit = true; wake.Set(); Drop(); }
        /// <summary>Try again now instead of waiting.</summary>
        public void Nudge() { if (State != Link.Ready) wake.Set(); }

        void Tell() { var c = Changed; if (c != null) c(); }
        void Set(Link s) { if (State == s) return; State = s; Tell(); }
        void Drop() { var c = live; if (c != null) c.Close(); }

        // ---- Commands ----

        void Send(Msg m)
        {
            var box = outbox;
            if (box == null || State != Link.Ready) return;
            try { box.Add(m.ToArray()); } catch (InvalidOperationException) { /* Just disconnected. */ }
        }

        static Msg KeyMsg(int code, int how) { return new Msg().Sub(10, new Msg().Int(1, code).Int(2, how)); }
        public void Press(int code) { Send(KeyMsg(code, Short)); }
        public void Hold(int code) { Send(KeyMsg(code, HoldStart)); }
        public void Release(int code) { Send(KeyMsg(code, HoldEnd)); }
        public void Open(string package) { Send(new Msg().Sub(90, new Msg().Str(1, "market://launch?id=" + package))); }

        /// <summary>Types into the text field that is open on the TV.</summary>
        public void Type(string text)
        {
            if (text.Length == 0) return;
            var value = new Msg().Int(1, text.Length).Int(2, text.Length).Str(3, text);
            Send(new Msg().Sub(21, new Msg().Int(1, imeCounter).Int(2, fieldCounter).Sub(3, new Msg().Int(1, 1).Sub(2, value))));
        }

        // ---- The connection ----

        void Loop()
        {
            int refused = 0, missed = 0;
            while (!quit)
            {
                if (!cfg.Paired) { Set(Link.NeedsPairing); wake.WaitOne(); refused = 0; continue; }
                bool heard = false;
                try
                {
                    Session(ref heard);
                    missed = 0;
                    refused = heard ? 0 : refused + 1;  // Hung up without a word: it doesn't know this PC.
                }
                catch (AuthenticationException) { missed = 0; refused++; }
                catch (Exception e)
                {
                    if (!(e is IOException || e is SocketException || e is ObjectDisposedException || e is InvalidDataException || e is TimeoutException || e is InvalidOperationException)) throw;
                    if (heard) missed = refused = 0; else missed++;
                }
                if (quit) return;
                IsOn = false;
                App = null;
                Set(refused >= 3 ? Link.NeedsPairing : Link.Offline);
                if (missed >= 2) Search();
                wake.WaitOne(heard ? 500 : refused >= 3 ? 30000 : 4000);
            }
        }

        SslStream Connect(int toPort, bool pinned, out TcpClient tcp, out X509Certificate2 server)
        {
            tcp = new TcpClient { NoDelay = true };
            live = tcp;
            try
            {
                if (!tcp.ConnectAsync(cfg.Host, toPort).Wait(4000)) throw new TimeoutException();
            }
            catch (AggregateException e) { tcp.Close(); throw new IOException("No answer", e.InnerException); }
            catch (TimeoutException) { tcp.Close(); throw; }
            X509Certificate2 seen = null;
            var ssl = new SslStream(tcp.GetStream(), false,
                (o, cert, chain, errors) =>
                {
                    // The Shield signs its own certificate, so it is checked against the one seen when pairing.
                    if (cert == null) return false;
                    seen = new X509Certificate2(cert);
                    return !pinned || string.IsNullOrEmpty(cfg.Pin) || cfg.Pin == Fingerprint(seen);
                },
                (o, host, local, remote, issuers) => me);
            ssl.ReadTimeout = ssl.WriteTimeout = 10000;
            try { ssl.AuthenticateAsClient(cfg.Host, new X509CertificateCollection { me }, SslProtocols.Tls12, false); }
            catch (Exception) { ssl.Dispose(); tcp.Close(); throw; }
            server = seen;
            return ssl;
        }

        static string Fingerprint(X509Certificate2 c)
        {
            using (var sha = SHA256.Create()) return BitConverter.ToString(sha.ComputeHash(c.RawData)).Replace("-", "");
        }

        static void Write(Stream s, byte[] body)
        {
            var m = new MemoryStream();
            Msg.Varint(m, (ulong)body.Length);
            m.Write(body, 0, body.Length);
            s.Write(m.GetBuffer(), 0, (int)m.Length);
            s.Flush();
        }

        /// <summary>The next message, or null when the other side hung up.</summary>
        static Fields Read(Stream s)
        {
            int len = 0;
            for (int shift = 0; ; shift += 7)
            {
                int b = s.ReadByte();
                if (b < 0) return null;
                len |= (b & 127) << shift;
                if (b < 128) break;
                if (shift >= 21) throw new InvalidDataException("Message too long");
            }
            var buf = new byte[len];
            for (int got = 0; got < len;)
            {
                int n = s.Read(buf, got, len - got);
                if (n <= 0) return null;
                got += n;
            }
            return new Fields(buf);
        }

        void Session(ref bool heard)
        {
            if (string.IsNullOrEmpty(cfg.Host)) throw new IOException("Not found");
            TcpClient tcp;
            X509Certificate2 server;
            var box = new BlockingCollection<byte[]>();
            using (var ssl = Connect(port, true, out tcp, out server))
            {
                try
                {
                    ssl.ReadTimeout = 20000;  // It pings every 5 seconds.
                    var sender = new Thread(() =>
                    {
                        try { foreach (var m in box.GetConsumingEnumerable()) Write(ssl, m); }
                        catch (Exception) { tcp.Close(); }  // The reader notices and starts over.
                    }) { IsBackground = true, Name = "Shield sender" };
                    sender.Start();
                    outbox = box;
                    while (!quit)
                    {
                        var m = Read(ssl);
                        if (m == null) return;
                        if (!heard)
                        {
                            heard = true;
                            string print = Fingerprint(server);
                            if (cfg.Pin != print) { cfg.Pin = print; RememberMac(); cfg.Save(); }
                        }
                        Handle(m, box);
                    }
                }
                finally { outbox = null; box.CompleteAdding(); tcp.Close(); }
            }
        }

        void Handle(Fields m, BlockingCollection<byte[]> box)
        {
            if (m.Has(8)) box.Add(new Msg().Sub(9, new Msg().Int(1, m.Sub(8).Int(1))).ToArray());
            else if (m.Has(1))
            {
                features = (Ping | Keys | Ime | PowerState | Volume | AppLinks) & (int)m.Sub(1).Int(1);
                box.Add(new Msg().Sub(1, new Msg().Int(1, features).Sub(2,
                    new Msg().Int(3, 1).Str(4, "1").Str(5, "atvremote").Str(6, "1.0.0"))).ToArray());
            }
            else if (m.Has(2)) box.Add(new Msg().Sub(2, new Msg().Int(1, features)).ToArray());
            else if (m.Has(40))
            {
                IsOn = m.Sub(40).Int(1) != 0;
                State = Link.Ready;
                Tell();
            }
            else if (m.Has(20))
            {
                var app = m.Sub(20).Sub(1);
                imeCounter = (int)app.Int(1);
                fieldCounter = (int)m.Sub(20).Sub(2).Int(1);
                App = app.Str(12);
                Tell();
            }
            else if (m.Has(22)) { if (m.Sub(22).Has(2)) fieldCounter = (int)m.Sub(22).Sub(2).Int(1); }
            else if (m.Has(21))
            {
                if (imeCounter == 0) imeCounter = (int)m.Sub(21).Int(1);
                if (fieldCounter == 0) fieldCounter = (int)m.Sub(21).Int(2);
            }
            else if (m.Has(50))
            {
                var v = m.Sub(50);
                VolumeMax = (int)v.Int(6);
                VolumeLevel = (int)v.Int(7);
                Muted = v.Int(8) != 0;
                Tell();
            }
        }

        // ---- Pairing ----

        SslStream pairStream;
        TcpClient pairTcp;
        X509Certificate2 pairServer;
        readonly object pairLock = new object();

        static Msg Pair() { return new Msg().Int(1, 2).Int(2, 200); }

        static Fields Expect(Stream s, int field)
        {
            var m = Read(s);
            if (m == null) throw new IOException("The TV closed the connection");
            if (m.Int(2) != 200 || !m.Has(field)) throw new InvalidDataException("The TV said no (" + m.Int(2) + ")");
            return m;
        }

        /// <summary>Makes the TV show a code.</summary>
        public void StartPairing()
        {
            if (Pairing == PairStep.Asking || Pairing == PairStep.Checking) return;
            Step(PairStep.Asking, null);
            ThreadPool.QueueUserWorkItem(_ =>
            {
                lock (pairLock)
                {
                    EndPairing();
                    try
                    {
                        if (string.IsNullOrEmpty(cfg.Host)) throw new IOException("Not found");
                        try { pairStream = Connect(pairPort, false, out pairTcp, out pairServer); }
                        catch (IOException)
                        {
                            if (!Search()) throw;
                            pairStream = Connect(pairPort, false, out pairTcp, out pairServer);
                        }
                        var hex = new Msg().Int(1, 3).Int(2, 6);
                        Write(pairStream, Pair().Sub(10, new Msg().Str(1, "atvremote").Str(2, "PC remote")).ToArray());
                        Expect(pairStream, 11);
                        Write(pairStream, Pair().Sub(20, new Msg().Sub(1, hex).Int(3, 1)).ToArray());
                        Expect(pairStream, 20);
                        Write(pairStream, Pair().Sub(30, new Msg().Sub(1, hex).Int(2, 1)).ToArray());
                        Expect(pairStream, 31);
                        Step(PairStep.EnterCode, null);
                    }
                    catch (Exception) { EndPairing(); Step(PairStep.Idle, "Can't reach the TV. Is it on?"); }
                }
            });
        }

        public void FinishPairing(string code)
        {
            if (Pairing != PairStep.EnterCode) return;
            Step(PairStep.Checking, null);
            ThreadPool.QueueUserWorkItem(_ =>
            {
                lock (pairLock)
                {
                    try
                    {
                        var hash = Secret(me, pairServer, code);
                        if (hash == null) { Step(PairStep.EnterCode, "That code doesn't match. Check the TV."); return; }
                        Write(pairStream, Pair().Sub(40, new Msg().Bytes(1, hash)).ToArray());
                        Expect(pairStream, 41);
                        cfg.Paired = true;
                        cfg.Pin = null;  // Taken from the first real connection.
                        cfg.Save();
                        EndPairing();
                        Pairing = PairStep.Idle;
                        PairError = null;
                        Set(Link.Connecting);
                        wake.Set();
                    }
                    catch (Exception) { EndPairing(); Step(PairStep.Idle, "The code ran out. Get a new one."); }
                }
            });
        }

        void Step(PairStep s, string error) { Pairing = s; PairError = error; Tell(); }

        void EndPairing()
        {
            if (pairStream != null) pairStream.Dispose();
            if (pairTcp != null) pairTcp.Close();
            pairStream = null;
            pairTcp = null;
        }

        /// <summary>Proves the code was read off this TV. Null when the code can't be right: its first two digits check the rest.</summary>
        internal static byte[] Secret(X509Certificate2 client, X509Certificate2 server, string code)
        {
            var b = new byte[3];
            if (code.Length != 6) return null;
            for (int i = 0; i < 3; i++)
                if (!byte.TryParse(code.Substring(i * 2, 2), System.Globalization.NumberStyles.AllowHexSpecifier, null, out b[i])) return null;
            var all = new List<byte>();
            foreach (var cert in new[] { client, server })
            {
                var p = cert.GetRSAPublicKey().ExportParameters(false);
                all.AddRange(p.Modulus.SkipWhile(x => x == 0));
                all.AddRange(p.Exponent.SkipWhile(x => x == 0));
            }
            all.Add(b[1]);
            all.Add(b[2]);
            using (var sha = SHA256.Create())
            {
                var hash = sha.ComputeHash(all.ToArray());
                return hash[0] == b[0] ? hash : null;
            }
        }

        // ---- Finding it ----

        [DllImport("iphlpapi.dll")]
        static extern int SendARP(int dest, int src, byte[] mac, ref int len);

        static string MacOf(IPAddress ip)
        {
            var mac = new byte[6];
            int len = 6;
            return SendARP(BitConverter.ToInt32(ip.GetAddressBytes(), 0), 0, mac, ref len) == 0 && len == 6 ? BitConverter.ToString(mac) : null;
        }

        void RememberMac()
        {
            IPAddress ip;
            if (!string.IsNullOrEmpty(cfg.Mac) || !IPAddress.TryParse(cfg.Host, out ip) || IPAddress.IsLoopback(ip)) return;
            cfg.Mac = MacOf(ip);
        }

        /// <summary>The TV moved to another address: look for it, at most every 5 minutes. True when it was found somewhere else.</summary>
        bool Search()
        {
            if (string.IsNullOrEmpty(cfg.Mac) || (DateTime.UtcNow - lastSearch).TotalMinutes < 5) return false;
            lastSearch = DateTime.UtcNow;
            var ip = Scan().FirstOrDefault(a => string.Equals(MacOf(a), cfg.Mac, StringComparison.OrdinalIgnoreCase));
            if (ip == null || cfg.Host == ip.ToString()) return false;
            cfg.Host = ip.ToString();
            cfg.Save();
            return true;
        }

        /// <summary>Everything on the home network that takes an Android TV remote.</summary>
        List<IPAddress> Scan()
        {
            var tries = new List<Tuple<IPAddress, TcpClient, Task>>();
            foreach (var own in NetworkInterface.GetAllNetworkInterfaces()
                .Where(n => n.OperationalStatus == OperationalStatus.Up && (n.NetworkInterfaceType == NetworkInterfaceType.Ethernet || n.NetworkInterfaceType == NetworkInterfaceType.Wireless80211))
                .Where(n => n.GetIPProperties().GatewayAddresses.Any(a => a.Address.AddressFamily == AddressFamily.InterNetwork))
                .SelectMany(n => n.GetIPProperties().UnicastAddresses).Select(a => a.Address)
                .Where(a => a.AddressFamily == AddressFamily.InterNetwork).Take(3))
                for (int i = 1; i < 255; i++)
                {
                    var b = own.GetAddressBytes();
                    if (b[3] == i) continue;
                    b[3] = (byte)i;
                    var ip = new IPAddress(b);
                    var c = new TcpClient();
                    var t = c.ConnectAsync(ip, port);
                    t.ContinueWith(x => { var seen = x.Exception; });
                    tries.Add(Tuple.Create(ip, c, t));
                }
            Thread.Sleep(1500);
            var open = tries.Where(t => t.Item3.Status == TaskStatus.RanToCompletion).Select(t => t.Item1).Distinct().ToList();
            foreach (var t in tries) t.Item2.Close();
            return open;
        }

        public sealed class Tv { public string Host, Mac, Name; }
        /// <summary>What the last look around found. Null before the first one.</summary>
        public List<Tv> Found { get; private set; }
        public bool Finding { get; private set; }

        public void FindTvs()
        {
            if (Finding) return;
            Finding = true;
            Tell();
            ThreadPool.QueueUserWorkItem(_ =>
            {
                var list = new List<Tv>();
                try { list = Scan().AsParallel().Select(Look).OrderBy(t => t.Name).ToList(); }
                catch (Exception) { /* Shown as nothing found; it can be tried again. */ }
                Found = list;
                Finding = false;
                Tell();
            });
        }

        /// <summary>A TV's name, read from its certificate. Shows nothing on the TV.</summary>
        internal Tv Look(IPAddress ip)
        {
            string name = null;
            try
            {
                using (var tcp = new TcpClient())
                {
                    if (tcp.ConnectAsync(ip, pairPort).Wait(3000))
                        using (var ssl = new SslStream(tcp.GetStream(), false, (o, cert, chain, errors) => { name = NameIn(cert.Subject); return true; }, (o, host, local, remote, issuers) => me))
                        {
                            ssl.ReadTimeout = ssl.WriteTimeout = 3000;
                            ssl.AuthenticateAsClient(ip.ToString(), new X509CertificateCollection { me }, SslProtocols.Tls12, false);
                        }
                }
            }
            catch (Exception) { /* The address will do. */ }
            return new Tv { Host = ip.ToString(), Mac = MacOf(ip), Name = name ?? "Android TV" };
        }

        /// <summary>"dnQualifier=mdarcy/mdarcy/SHIELD Android TV, CN=…" gives "SHIELD Android TV".</summary>
        internal static string NameIn(string subject)
        {
            var m = Regex.Match(subject, @"(?:dnQualifier|OID\.2\.5\.4\.46)=""?([^,""]+)", RegexOptions.IgnoreCase);
            if (!m.Success) return null;
            string n = m.Groups[1].Value.Split('/').Last().Trim();
            return n.Length == 0 ? null : n;
        }

        public void Use(Tv tv)
        {
            cfg.UseTv(tv.Host, tv.Mac, tv.Name);
            Restart();
        }

        /// <summary>The TV in the settings changed.</summary>
        public void Restart()
        {
            State = Link.NeedsPairing;
            Pairing = PairStep.Idle;
            PairError = null;
            Drop();
            wake.Set();
            Tell();
        }
    }
}
