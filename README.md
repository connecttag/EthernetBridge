# جسر الإيثرنت | Universal Ethernet Bridge (`EthernetBridge`)

تطبيق أندرويد مستقل وعام لتوصيل وتوجيه شبكات الإيثرنت (`RJ45 / USB-LAN`, `eth0`) عبر الواي فاي أو شبكات الـ 4G/5G أو نفق **WireGuard VPN** الاختياري، بدون الحاجة لصلاحيات الروت (مع دعم اختياري لـ `L3 NAT Masquerade` للأجهزة التي تملك صلاحية Root).

Standalone general-purpose Android application for universal Ethernet (`RJ45 / USB-LAN`, `eth0`) port forwarding, Non-Root Direct Subnet Gateway (`SOCKS5 / HTTP / Auto-PAC`), and optional **WireGuard VPN** tunneling.

---

## ✨ المزايا الرئيسية | Key Features

- **بوابة التوجيه المباشر بدون روت (`Non-Root Direct Subnet Gateway`):**
  - تتيح لجميع الأجهزة المتصلة بنفق WireGuard أو الشبكة المحلية فتح عناوين أجهزة الإيثرنت مباشرةً في المتصفح والتطبيقات (مثل `http://192.168.1.64` أو `rtsp://192.168.1.64:554`) دون الحاجة لصلاحية Root عبر خادم `SOCKS5 / SOCKS4 / HTTP CONNECT` وملف التوجيه التلقائي `Auto-PAC` (`/proxy.pac`) والرابط المباشر (`/ip/<target>/`).
- **ماسح أجهزة الإيثرنت الآلي (`Ethernet LAN Device Scanner`):**
  - فحص سريع لنطاق الشبكة `/24` عبر كابل الإيثرنت (`eth0`) لاكتشاف الكاميرات والمتحكمات والمنافذ المفتوحة (`80, 554, 8000, 443, 22, 8080`) وإعداد قواعد التوجيه وعنوان الشبكة بضغطة واحدة.
- **تهيئة مرنة لعناوين الإيثرنت (`Automatic / Manual / DHCP`):**
  - دعم التوصيل المباشر (`Direct OTG Cable`) بدون راوتر أو DHCP عبر إنشاء شبكة `/24` محلية تلقائياً على منفذ `eth0`.
- **نسختا إنتاج مستقلتان (`Product Flavors`):**
  - `direct`: نسخة الاتصال الشبكي المباشر (`com.bridge.ethernet.direct`).
  - `wireguard`: نسخة مدعومة بعميل ومفاتيح WireGuard VPN (`com.bridge.ethernet.wg`).
- **المراقب الذاتي والنسخ الاحتياطي (`Connection Watchdog & JSON Backup/Restore`):**
  - إصلاح تلقائي لعنوان الإيثرنت وإعادة ربط القواعد المنتظرة عند انقطاع الكابل، مع تصدير واستيراد كامل الإعدادات بصيغة JSON.

---

## 📦 نسخ الإنتاج الجاهزة | Release APKs

تتوفر نسخ الإنتاج الموقعة (`Direct` و `WireGuard`) في قسم **[Releases](https://github.com/connecttag/EthernetBridge/releases)**.
