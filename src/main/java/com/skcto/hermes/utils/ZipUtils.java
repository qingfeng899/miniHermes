package com.skcto.hermes.utils;

import java.io.*;
import java.nio.file.Files;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class ZipUtils {
    /**
     * 解压 zip 文件到指定目录
     *
     * @param zipFilePath 压缩包路径
     * @param destDirPath 解压目标目录
     * @throws IOException
     */
    public static void unzip(String zipFilePath, String destDirPath) throws IOException {
        File destDir = new File(destDirPath);
        if (!destDir.exists()) {
            destDir.mkdirs();
        }

        try (ZipInputStream zipIn = new ZipInputStream(new FileInputStream(zipFilePath))) {
            ZipEntry entry;
            while ((entry = zipIn.getNextEntry()) != null) {

                File destFile = new File(destDir, entry.getName());

                if (!destFile.getCanonicalPath().startsWith(destDir.getCanonicalPath())) {// 安全校验：防止目录穿越漏洞
                    throw new IOException("非法的文件路径：" + entry.getName());
                }

                //判断读到的是文件还是文件夹
                if (entry.isDirectory()) {
                    //文件夹：在dest处新建一个文件夹
                    destFile.mkdirs();
                } else {
                    //文件：读取zip中的文件，并拷贝到dest文件夹下（按照层级目录存放）
                    // 文件：先确保父目录存在，再安全写入
                    destFile.getParentFile().mkdirs();

                    // 用 try-with-resources 自动关闭输出流
                    try (BufferedOutputStream bos = new BufferedOutputStream(new FileOutputStream(destFile))) {
                        byte[] buffer = new byte[8192];
                        int len;
                        while ((len = zipIn.read(buffer)) != -1) {
                            bos.write(buffer, 0, len);
                        }
                    }
                }
                zipIn.closeEntry();
            }
        }
    }
}
//  new File(destFile.getParent()).mkdirs();
// try (BufferedOutputStream bos = new BufferedOutputStream(new FileOutputStream(destFile))) {
//                        byte[] buffer = new byte[4096];
//                        int len;
//                        while ((len = zipIn.read(buffer)) != -1) {
//                            bos.write(buffer, 0, len);
//                        }
//                    }