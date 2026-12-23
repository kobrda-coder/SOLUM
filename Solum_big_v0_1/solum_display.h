#ifndef SOLUM_DISPLAY_H
#define SOLUM_DISPLAY_H

#include <stdbool.h>
#include <stdint.h>

#include "app_protocol.h"

void solum_display_init(void);
bool solum_display_render(const app_state_t *state);

bool solum_display_bitmap_begin(uint16_t width, uint16_t height, uint32_t data_len);
bool solum_display_bitmap_write(uint32_t offset, const uint8_t *data, uint16_t len);
bool solum_display_bitmap_is_complete(void);
bool solum_display_bitmap_commit(void);
void solum_display_bitmap_clear(void);

typedef struct {
  uint32_t magic;
  uint32_t step;
  uint32_t busy_waits;
  uint32_t busy_timeouts;
  uint32_t last_busy_status;
  uint32_t last_error;
  uint32_t bytes_streamed;
  uint32_t refresh_count;
} solum_display_trace_t;

extern volatile solum_display_trace_t g_solum_display_trace;

#endif
