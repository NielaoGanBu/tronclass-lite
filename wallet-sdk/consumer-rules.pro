# Only included in -PwalletSdk=true builds. Preserve the public provider boundary
# in integration builds that intentionally have no concrete provider installed.
-keep interface top.nyqking.wallet.WalletAccess { public *; }
-keep interface top.nyqking.wallet.WalletService { public *; }
-keep interface top.nyqking.wallet.WalletLogin
-keep class top.nyqking.wallet.WalletLogin$* { public <init>(...); public static *** INSTANCE; }
-keep class top.nyqking.wallet.WalletController { public *; }
# The host provider, not the APK's fallback branch, constructs these responses.
# Without their constructors R8 infers that a connected owner / quote can only be null.
-keep class top.nyqking.wallet.WalletId { public <init>(...); }
-keep class top.nyqking.wallet.ProjectItem { public <init>(...); }
-keep class top.nyqking.wallet.WalletInfo { public <init>(...); }
-keep class top.nyqking.wallet.Balance { public <init>(...); }
-keep class top.nyqking.wallet.RechargeQuotaItem { public <init>(...); }
-keep class top.nyqking.wallet.RechargeOptions { public <init>(...); }
-keep class top.nyqking.wallet.Order { public <init>(...); }
-keep class top.nyqking.wallet.Checkout { public <init>(...); }
-keep class top.nyqking.wallet.Receipt { public <init>(...); }
