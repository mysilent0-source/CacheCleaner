package com.rayan.cachecleaner;

interface ICacheCleanerService {
    int getUid();
    String trimCaches(long desiredFreeBytes);
}
