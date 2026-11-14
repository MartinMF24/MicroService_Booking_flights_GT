package com.uade.microservices.flights.shared.response;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.NON_NULL)
public class ApiResponse<T> {

    private boolean success;
    private String message;
    private T data;
    private String type;
    private String title;
    private Integer status;
    private String detail;
    private String instance;

    public ApiResponse() {
    }

    public ApiResponse(boolean success, String message, T data) {
        this.success = success;
        this.message = message;
        this.data = data;
    }

    public static <T> ApiResponse<T> success(T data) {
        return new ApiResponse<>(true, "Operation successful", data);
    }

    public static <T> ApiResponse<T> success(String message, T data) {
        return new ApiResponse<>(true, message, data);
    }

    public static <T> ApiResponse<T> problem(int status, String title, String detail, String instance) {
        ApiResponse<T> response = new ApiResponse<>(false, detail, null);
        response.setType("about:blank");
        response.setTitle(title != null ? title : "Error");
        response.setStatus(status);
        response.setDetail(detail);
        response.setInstance(instance != null && !instance.isBlank() ? instance : "/api/microservicios/sync-flights");
        return response;
    }

    public static <T> ApiResponse<T> error(int status, String title, String detail, String instance) {
        return problem(status, title, detail, instance);
    }

    public static <T> ApiResponse<T> error(String message) {
        return problem(400, "Bad Request", message, "/api/microservicios/sync-flights");
    }

    public boolean isSuccess() {
        return success;
    }

    public void setSuccess(boolean success) {
        this.success = success;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public T getData() {
        return data;
    }

    public void setData(T data) {
        this.data = data;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }

    public String getDetail() {
        return detail;
    }

    public void setDetail(String detail) {
        this.detail = detail;
    }

    public String getInstance() {
        return instance;
    }

    public void setInstance(String instance) {
        this.instance = instance;
    }
}
