-keep class com.zxhhyj.ffmpeg.NativeFfmpegBindings {
    native <methods>;
}
-keep class com.zxhhyj.ffmpeg.AVDataSourceBridge {
    int readAt(long, int);
    long size();
    void close();
}
