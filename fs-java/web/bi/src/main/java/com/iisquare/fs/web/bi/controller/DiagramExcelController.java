package com.iisquare.fs.web.bi.controller;

import com.iisquare.fs.base.core.util.ApiUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.web.bi.service.ExcelFileService;
import com.iisquare.fs.web.core.rbac.Permission;
import com.iisquare.fs.web.core.rbac.PermitControllerBase;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/diagram/excel")
public class DiagramExcelController extends PermitControllerBase {

    @Autowired
    ExcelFileService excelFileService;

    @RequestMapping("/list")
    @Permission({"bi:diagram:"})
    public String listAction(@RequestBody(required = false) Map<String, Object> param) {
        return ApiUtil.echoResult(excelFileService.list(
                null == param ? new LinkedHashMap<>() : param));
    }

    @PostMapping("/upload")
    @Permission({"bi:diagram:add", "bi:diagram:modify"})
    public String uploadAction(@RequestParam("file") MultipartFile file) {
        return ApiUtil.echoResult(excelFileService.upload(file));
    }

    @PostMapping("/delete")
    @Permission({"bi:diagram:add", "bi:diagram:modify"})
    public String deleteAction(@RequestBody Map<?, ?> param) {
        return ApiUtil.echoResult(excelFileService.delete(DPUtil.parseString(param.get("id"))));
    }

}
