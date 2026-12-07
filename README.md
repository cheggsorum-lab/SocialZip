# SocialZip

Instagram profilindeki tüm **reels** videolarını veya X (Twitter) profilindeki tüm **fotoğraf ve videoları**
tek tıkla indirip `İndirilenler/<kullanıcıadı>.zip` olarak kaydeden Android uygulaması.

## Derleme
1. Android Studio (Koala veya üstü) ile `SocialZip` klasörünü aç; Gradle sync otomatik çalışır.
2. Telefonu bağla (veya emülatör) ve **Run** de. (minSdk 29 / Android 10+)

## Kullanım
1. Uygulamada **Instagram girişi** ve/veya **X girişi** ile kendi hesabınla bir kez giriş yap
   (oturum WebView'de saklanır, şifren uygulamaya gelmez).
2. Profil linkini yapıştır (panoda link varsa otomatik dolar), **İNDİR**'e bas.
3. Sonuç: `İndirilenler/<kullanıcıadı>.zip`

## Önemli notlar
- Instagram ve X bu iş için resmi API sunmaz; uygulama, giriş yaptığın oturumla sitelerin **resmi olmayan
  web uç noktalarını** kullanır. Bu uç noktalar haber verilmeden değişebilir; o zaman
  `InstagramClient.kt` / `XClient.kt` güncellenmelidir.
- Çok fazla istek hesabının geçici kısıtlanmasına yol açabilir. Uygulama istekler arasında bekler ve
  429 hatasında 60 sn bekleyip tekrar dener. Çok büyük profillerde bol sabır gerekir.
- Gizli (private) hesaplar yalnızca o hesabı takip ediyorsan indirilebilir.
- Her iki platformun kullanım şartları otomatik toplu indirmeyi kısıtlayabilir ve içerik sahiplerinin
  telif hakkı vardır. Yalnızca kendi içeriğin veya indirme iznin olan içerik için kullan.
- Uzun indirmelerde ekran açık kalır (FLAG_KEEP_SCREEN_ON); uygulamayı arka plana atma.
- X tarafında sorgu kimlikleri X'in JS dosyalarından otomatik bulunur; bulunamazsa hata verir.
