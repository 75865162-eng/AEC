package com.aec.amazon.adv.batch.service.impl;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import com.aec.amazon.adv.batch.dao.AdvBatchFileMapper;
import com.aec.amazon.adv.batch.pojo.AdvBatchFile;
import com.aec.amazon.adv.batch.service.IBatchFileService;
import com.aec.amazon.adv.common.pojo.BaseException;

import jakarta.annotation.Resource;

/**
 * 文件上传与管理。
 * 安全约束：仅允许 xlsx/xls/csv/zip；单文件<=20MB；最多50个；ZIP解压后总容量<=100MB；
 * 防路径穿越（拒绝含 .. / 绝对路径 / 反斜杠的条目）；ZIP嵌套深度限制。
 */
@Service
public class BatchFileServiceImpl implements IBatchFileService {

    @Resource
    private AdvBatchFileMapper fileMapper;

    private static final long MAX_SINGLE = 20L * 1024 * 1024;      // 20MB
    private static final long MAX_TOTAL_UNZIP = 100L * 1024 * 1024; // 100MB
    private static final int MAX_FILES = 50;
    private static final int MAX_ZIP_ENTRIES = 200;

    private static final String[] ALLOWED_EXT = {"xlsx", "xls", "csv", "zip"};

    @Override
    public void validateUpload(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BaseException("上传文件为空");
        }
        if (file.getSize() > MAX_SINGLE) {
            throw new BaseException("单个文件超过20MB限制：" + file.getOriginalFilename());
        }
        String ext = extOf(file.getOriginalFilename());
        boolean ok = false;
        for (String a : ALLOWED_EXT) if (a.equals(ext)) { ok = true; break; }
        if (!ok) {
            throw new BaseException("不支持的文件类型：" + ext + "（仅xlsx/xls/csv/zip）");
        }
    }

    @Override
    public List<AdvBatchFile> saveFiles(BigInteger taskId, MultipartFile[] files, String uploader) {
        if (files == null || files.length == 0) {
            throw new BaseException("未上传任何文件");
        }
        List<AdvBatchFile> saved = new ArrayList<AdvBatchFile>();
        int count = 0;
        for (MultipartFile file : files) {
            validateUpload(file);
            String name = file.getOriginalFilename();
            String ext = extOf(name);
            if ("zip".equals(ext)) {
                List<Extracted> extracted = safeExtractZip(file);
                for (Extracted ex : extracted) {
                    if (count++ >= MAX_FILES) throw new BaseException("文件数量超过" + MAX_FILES + "限制");
                    saved.add(persist(taskId, ex.name, "ZIP", name, ex.bytes));
                }
            } else {
                if (count++ >= MAX_FILES) throw new BaseException("文件数量超过" + MAX_FILES + "限制");
                try {
                    saved.add(persist(taskId, name, "UPLOAD", null, file.getBytes()));
                } catch (IOException e) {
                    throw new BaseException("读取文件失败：" + name);
                }
            }
        }
        return saved;
    }

    @Override
    public List<AdvBatchFile> listByTask(BigInteger taskId) {
        return fileMapper.selectByExample(exampleByTask(taskId));
    }

    private tk.mybatis.mapper.entity.Example exampleByTask(BigInteger taskId) {
        tk.mybatis.mapper.entity.Example e = new tk.mybatis.mapper.entity.Example(AdvBatchFile.class);
        e.createCriteria().andEqualTo("taskId", taskId);
        e.setOrderByClause("id asc");
        return e;
    }

    private AdvBatchFile persist(BigInteger taskId, String fileName, String source,
                                  String archiveName, byte[] bytes) {
        AdvBatchFile f = new AdvBatchFile();
        f.setTaskId(taskId);
        f.setFileName(safeName(fileName));
        f.setSource(source);
        f.setArchiveName(archiveName);
        f.setStorePath(""); // 内容为本次处理驻留内存；原始字节可由后续对象存储扩展落盘
        f.setFileSize((long) bytes.length);
        f.setFileType(extOf(fileName));
        f.setCreateTime(new Date());
        f.setContent(bytes); // 内存传递，@Transient不落库
        fileMapper.insertSelective(f);
        return f;
    }

    /** ZIP安全解压：校验条目名、数量、容量，防路径穿越与嵌套炸弹 */
    private List<Extracted> safeExtractZip(MultipartFile file) {
        List<Extracted> out = new ArrayList<Extracted>();
        long total = 0;
        int entries = 0;
        try (ZipInputStream zis = new ZipInputStream(file.getInputStream())) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.isDirectory()) { zis.closeEntry(); continue; }
                entries++;
                if (entries > MAX_ZIP_ENTRIES) {
                    throw new BaseException("ZIP内文件数超过" + MAX_ZIP_ENTRIES + "限制");
                }
                String name = entry.getName();
                if (name.contains("..") || name.startsWith("/") || name.contains("\\")
                        || name.indexOf(':') >= 0) {
                    throw new BaseException("ZIP包含非法路径条目：" + name);
                }
                String ext = extOf(name);
                boolean ok = false;
                for (String a : ALLOWED_EXT) if (a.equals(ext)) { ok = true; break; }
                if (!ok) {
                    throw new BaseException("ZIP内不支持的文件类型：" + name);
                }
                if ("zip".equals(ext)) {
                    // 禁止嵌套ZIP，防止解压炸弹
                    throw new BaseException("ZIP内不允许再包含ZIP：" + name);
                }
                byte[] bytes = readAll(zis);
                total += bytes.length;
                if (total > MAX_TOTAL_UNZIP) {
                    throw new BaseException("ZIP解压后总容量超过100MB限制");
                }
                if (bytes.length > MAX_SINGLE) {
                    throw new BaseException("ZIP内单文件超过20MB：" + name);
                }
                out.add(new Extracted(safeName(name), bytes));
                zis.closeEntry();
            }
        } catch (IOException e) {
            throw new BaseException("ZIP解压失败：" + e.getMessage());
        }
        if (out.isEmpty()) {
            throw new BaseException("ZIP内未找到有效Excel/CSV文件");
        }
        return out;
    }

    private byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) {
            bos.write(buf, 0, n);
        }
        return bos.toByteArray();
    }

    /** 取扩展名（小写） */
    public static String extOf(String name) {
        if (name == null) return "";
        int i = name.lastIndexOf('.');
        if (i < 0 || i == name.length() - 1) return "";
        return name.substring(i + 1).toLowerCase();
    }

    /** 只保留文件名，去掉路径 */
    private String safeName(String name) {
        if (name == null) return "";
        String n = name.replace('\\', '/');
        int i = n.lastIndexOf('/');
        return i >= 0 ? n.substring(i + 1) : n;
    }

    private static class Extracted {
        final String name;
        final byte[] bytes;
        Extracted(String name, byte[] bytes) { this.name = name; this.bytes = bytes; }
    }
}
