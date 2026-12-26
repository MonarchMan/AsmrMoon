# Retrofit 的内置规则保留接口和协程签名。Gson 还要读取响应包装类与 DTO 的泛型和原始字段名。
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*
-keep class dev.asmrmoon.data.remote.ResponseBody { <fields>; <init>(...); }
-keep class dev.asmrmoon.data.remote.dto.** { <fields>; <init>(...); }

# 这些模型直接参与站点 JSON 读写或 Room 中的目录快照。压缩前后的缓存格式必须兼容。
-keep class dev.asmrmoon.model.Account { <fields>; <init>(...); }
-keep class dev.asmrmoon.model.Artwork { <fields>; <init>(...); }
-keep class dev.asmrmoon.model.Author { <fields>; <init>(...); }
-keep class dev.asmrmoon.model.Comment { <fields>; <init>(...); }
-keep class dev.asmrmoon.model.ReplyTarget { <fields>; <init>(...); }
-keep class dev.asmrmoon.model.Permissions { <fields>; <init>(...); }
-keep class dev.asmrmoon.model.MediaEntry { <fields>; <init>(...); }
-keep class dev.asmrmoon.model.Restriction { <fields>; <init>(...); }
-keep class dev.asmrmoon.data.cache.DirectorySnapshot { <fields>; <init>(...); }

# 媒体类型、播放模式和外观以枚举名存储，升级时需要读回旧值。
-keepclassmembers enum dev.asmrmoon.model.** { public static final ** *; }
