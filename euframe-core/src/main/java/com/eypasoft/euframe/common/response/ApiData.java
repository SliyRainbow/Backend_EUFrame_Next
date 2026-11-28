package com.eypasoft.euframe.common.response;

/** A successful single-resource representation in the versioned JSON API. */
public record ApiData<T>(T data) { }
