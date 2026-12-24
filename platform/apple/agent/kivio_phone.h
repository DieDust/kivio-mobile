#ifndef KIVIO_PHONE_H
#define KIVIO_PHONE_H
#include <stddef.h>
#include <stdint.h>
#ifdef __cplusplus
extern "C" {
#endif
uint64_t kivio_apple_reserve(void);
void kivio_apple_cancel(uint64_t id);
char *kivio_apple_request(uint64_t id, const uint8_t *bytes, size_t length);
void kivio_apple_free(char *ptr);
#ifdef __cplusplus
}
#endif
#endif
