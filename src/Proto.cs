using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text;

namespace ShieldRemote
{
    /// <summary>Just enough protobuf to write the messages the Shield's remote service expects.</summary>
    sealed class Msg
    {
        readonly MemoryStream s = new MemoryStream();

        public static void Varint(Stream s, ulong v)
        {
            while (v > 127) { s.WriteByte((byte)(v | 128)); v >>= 7; }
            s.WriteByte((byte)v);
        }

        public Msg Int(int field, long v) { Varint(s, (ulong)field << 3); Varint(s, (ulong)v); return this; }
        public Msg Bytes(int field, byte[] b) { Varint(s, (ulong)field << 3 | 2); Varint(s, (ulong)b.Length); s.Write(b, 0, b.Length); return this; }
        public Msg Str(int field, string v) { return Bytes(field, Encoding.UTF8.GetBytes(v)); }
        public Msg Sub(int field, Msg m) { return Bytes(field, m.ToArray()); }
        public byte[] ToArray() { return s.ToArray(); }
    }

    /// <summary>A parsed message. Unknown fields are kept and ignored.</summary>
    sealed class Fields
    {
        struct F { public int Num; public long Val; public byte[] Data; }
        readonly List<F> all = new List<F>();

        public Fields(byte[] b)
        {
            int i = 0;
            while (i < b.Length)
            {
                ulong tag = Read(b, ref i);
                var f = new F { Num = (int)(tag >> 3) };
                switch ((int)(tag & 7))
                {
                    case 0: f.Val = (long)Read(b, ref i); break;
                    case 1: Skip(b, ref i, 8); break;
                    case 2:
                        ulong n = Read(b, ref i);
                        if (n > (ulong)(b.Length - i)) throw new InvalidDataException("Message cut short");
                        f.Data = new byte[(int)n];
                        Array.Copy(b, i, f.Data, 0, (int)n);
                        i += (int)n;
                        break;
                    case 5: Skip(b, ref i, 4); break;
                    default: throw new InvalidDataException("Unknown wire type");
                }
                all.Add(f);
            }
        }

        static void Skip(byte[] b, ref int i, int n)
        {
            if (n > b.Length - i) throw new InvalidDataException("Message cut short");
            i += n;
        }

        static ulong Read(byte[] b, ref int i)
        {
            ulong v = 0;
            for (int shift = 0; shift < 64; shift += 7)
            {
                if (i >= b.Length) throw new InvalidDataException("Message cut short");
                byte x = b[i++];
                v |= (ulong)(x & 127) << shift;
                if (x < 128) return v;
            }
            throw new InvalidDataException("Bad number");
        }

        public bool Has(int num) { return all.Any(f => f.Num == num); }
        public long Int(int num) { return all.Where(f => f.Num == num).Select(f => f.Val).LastOrDefault(); }
        public string Str(int num) { return Encoding.UTF8.GetString(Data(num)); }
        public Fields Sub(int num) { return new Fields(Data(num)); }
        byte[] Data(int num) { return all.Where(f => f.Num == num && f.Data != null).Select(f => f.Data).LastOrDefault() ?? new byte[0]; }
    }
}
