# cortes-audio.ps1 <pid> <segundos> <salida>: huecos de silencio en lo que Windows recibe de ese proceso (lo silencia en el mezclador)
param([int]$Id,[int]$Secs,[string]$Out)
Add-Type @"
using System;using System.IO;using System.Diagnostics;using System.Threading;using System.Runtime.InteropServices;using System.Collections.Generic;
public static class Med{
[ComImport,Guid("BCDE0395-E52F-467C-8E3D-C4579291692E")]class Enumr{}
[Guid("A95664D2-9614-4F35-A746-DE8DB63617E6"),InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]interface IEnum{int a();[PreserveSig]int GetDefaultAudioEndpoint(int f,int r,out IDev d);}
[Guid("D666063F-1587-4E43-81F1-B948E807363F"),InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]interface IDev{[PreserveSig]int Activate(ref Guid i,int c,IntPtr p,[MarshalAs(UnmanagedType.IUnknown)]out object o);}
[Guid("77AA99A0-1BD6-484F-8BC7-2C654C9A9B6F"),InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]interface IMgr{int a();int b();[PreserveSig]int GetSessionEnumerator(out ISes e);}
[Guid("E2F5BB11-0570-40CA-ACDD-3AA01277DEE8"),InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]interface ISes{[PreserveSig]int GetCount(out int n);[PreserveSig]int GetSession(int i,[MarshalAs(UnmanagedType.IUnknown)]out object s);}
[Guid("bfb7ff88-7239-4fc9-8fa2-07c950be9c6d"),InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]interface ICtl{int a();int b();int c();int d();int e();int f();int g();int h();int i();int j();int k();[PreserveSig]int GetProcessId(out uint p);}
[Guid("C02216F6-8C67-4B5B-9D00-D008E73E0064"),InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]interface IMeter{[PreserveSig]int GetPeakValue(out float p);}
[Guid("87CE5498-68D6-44E5-9215-6DA47EF883D8"),InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]interface IVol{int a();int b();[PreserveSig]int SetMute(bool m,ref Guid g);}
[DllImport("winmm.dll")]static extern int timeBeginPeriod(int n);
public static void Run(uint pid,int secs,string path){timeBeginPeriod(1);Process.GetCurrentProcess().PriorityClass=ProcessPriorityClass.High;Thread.CurrentThread.Priority=ThreadPriority.Highest;
 var en=(IEnum)new Enumr();IDev d;en.GetDefaultAudioEndpoint(0,1,out d);Guid g=typeof(IMgr).GUID;object o;d.Activate(ref g,23,IntPtr.Zero,out o);var m=(IMgr)o;
 var w=new StreamWriter(path);var tz=new StreamWriter(path+".traza");var sw=Stopwatch.StartNew();IMeter mt=null;long zero=-1,prev=0;float mx=0;long nextLook=0;bool loud=false;int muestras=0,tarde=0;
 while(sw.ElapsedMilliseconds<secs*1000L){long t=sw.ElapsedMilliseconds;
  if(mt==null&&t>=nextLook){nextLook=t+300;ISes e;m.GetSessionEnumerator(out e);int n;e.GetCount(out n);for(int i=0;i<n;i++){object s;e.GetSession(i,out s);uint p;((ICtl)s).GetProcessId(out p);if(p==pid){mt=(IMeter)s;Guid z=Guid.Empty;((IVol)s).SetMute(true,ref z);w.WriteLine("sesion "+t);}}}
  if(mt!=null){float p;mt.GetPeakValue(out p);muestras++;tz.WriteLine(DateTimeOffset.Now.ToUnixTimeMilliseconds()+" "+p.ToString("E3",System.Globalization.CultureInfo.InvariantCulture));if(t-prev>12)tarde++;if(p>mx)mx=p;
   if(p<=0f){if(zero<0)zero=t;}else{if(zero>=0&&loud&&t-zero>=15)w.WriteLine(DateTimeOffset.Now.ToUnixTimeMilliseconds()+" hueco "+(t-zero));zero=-1;loud=true;}}
  prev=t;Thread.Sleep(3);}
 w.WriteLine("fin pico="+mx+" muestras="+muestras+" tarde="+tarde);w.Close();tz.Close();}}
"@
[Med]::Run($Id,$Secs,$Out)
