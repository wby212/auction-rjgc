package com.example.propertyauction.common.persistence;

import org.springframework.dao.DataIntegrityViolationException;

public class GeneratedId {
    private long id;

    public long getId() {
        if (id <= 0) {
            throw new DataIntegrityViolationException("The insert did not return a generated ID");
        }
        return id;
    }

    public void setId(long id) {
        this.id = id;
    }
}
