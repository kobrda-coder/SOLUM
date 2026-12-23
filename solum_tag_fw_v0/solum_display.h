#ifndef SOLUM_DISPLAY_H
#define SOLUM_DISPLAY_H

#include <stdbool.h>
#include <stdint.h>

#include "app_protocol.h"

void solum_display_init(void);
bool solum_display_render(const app_state_t *state);

bool solum_display_bitmap_begin(uint16_t width, uint16_t height, uint16_t data_len);
bool solum_display_bitmap_write(uint16_t offset, const uint8_t *data, uint16_t len);
bool solum_display_bitmap_is_complete(void);
bool solum_display_bitmap_commit(void);
void solum_display_bitmap_clear(void);

#endif
