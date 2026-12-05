package com.aec.admin.controller;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.aec.admin.common.exception.BizException;
import com.aec.common.result.Result;
import com.aec.common.service.impl.StorageService;

import cn.hutool.core.util.IdUtil;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiImplicitParam;
import io.swagger.annotations.ApiImplicitParams;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;

import java.util.Set;

@Api(tags = "文件接口")
@RestController
@RequestMapping("/api/v1/files")
@RequiredArgsConstructor
public class FileController {

    private final StorageService storageService;

    /** 允许上传的扩展名白名单（防止上传 jsp/html 等可执行文件） */
    private static final Set<String> ALLOWED_EXT = Set.of(
            "jpg", "jpeg", "png", "gif", "bmp", "webp", "ico",
            "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv", "zip");

    /** 校验 path 合法性：格式须为 /bucket/dir 或 bucket/dir，且不含路径穿越与非法字符 */
    private static void validatePath(String path) {
        if (path == null || path.isBlank() || path.contains("..") || path.contains("\\")
                || path.contains(";") || path.contains("'")) {
            throw new BizException("文件路径不合法");
        }
        int lastIndex = path.lastIndexOf("/");
        // 至少需要一个 '/' 且其后有目录名，避免 substring 越界
        if (lastIndex <= 0 || lastIndex >= path.length() - 1) {
            throw new BizException("文件路径格式不合法，应为 /bucket/dir");
        }
    }

    @PostMapping
    @ApiOperation(value = "文件上传")
    @ApiImplicitParams({
            @ApiImplicitParam(name = "file", value = "文件", paramType = "form", dataType = "__file"),
            @ApiImplicitParam(name = "path", value = "路径", paramType = "query", dataType = "string")
    })
    public Result<String> upload(
            @RequestParam(value = "file") MultipartFile file,
            @RequestParam(value = "path") String path
    ) {
        validatePath(path);
        if (file == null || file.isEmpty() || file.getOriginalFilename() == null) {
            throw new BizException("上传文件不能为空");
        }
        int lastIndex = path.lastIndexOf("/");
        int prevIndex = path.lastIndexOf("/", lastIndex - 1);
        if (prevIndex < 0) {
            throw new BizException("文件路径格式不合法，应为 /bucket/dir");
        }
        String bucketName = path.substring(prevIndex + 1, lastIndex);
        if (bucketName.isBlank()) {
            throw new BizException("bucket 不能为空");
        }
        String originName = file.getOriginalFilename();
        int dotIndex = originName.lastIndexOf(".");
        if (dotIndex < 0 || dotIndex == originName.length() - 1) {
            throw new BizException("文件缺少合法扩展名");
        }
        String suffix = originName.substring(dotIndex + 1).toLowerCase();
        if (!ALLOWED_EXT.contains(suffix)) {
            throw new BizException("不允许上传该文件类型");
        }
        try {
            String name = IdUtil.simpleUUID() + "." + suffix;
            String fullName = path.substring(lastIndex + 1) + "/" + name;
            storageService.putObject(bucketName, fullName, file.getInputStream());
            String resultPath = storageService.getBucketPath() + "/" + fullName;
            return Result.success(resultPath);
        } catch (Exception e) {
            throw new BizException("文件上传失败");
        }
    }

    @DeleteMapping
    @ApiOperation(value = "文件删除")
    @ApiImplicitParams({
            @ApiImplicitParam(name = "path", value = "文件路径", required = true, paramType = "query"),
    })
    public Result<?> removeFile(@RequestParam String path) {
        validatePath(path);
        int lastIndex = path.lastIndexOf("/");
        int prevIndex = path.lastIndexOf("/", lastIndex - 1);
        if (prevIndex < 0) {
            throw new BizException("文件路径格式不合法，应为 /bucket/dir/file");
        }
        String bucketName = path.substring(prevIndex + 1, lastIndex);
        String objectName = path.substring(lastIndex + 1);
        if (bucketName.isBlank() || objectName.isBlank()) {
            throw new BizException("bucket 与对象名不能为空");
        }
        storageService.removeObject(bucketName, objectName);
        return Result.success();
    }

}
