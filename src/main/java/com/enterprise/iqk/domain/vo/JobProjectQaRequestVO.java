package com.enterprise.iqk.domain.vo;

import lombok.Data;

@Data
public class JobProjectQaRequestVO {
    private Long projectId;
    private String projectUrl;
    private String question;
    private String modelProfile;
    private String chatId;
}
