/*
 * PSXRecomp Android smoke-test program. Original code for this repository.
 *
 * Talks to the hardware directly (GPU, SPU, SIO port 1, I_STAT) so the test
 * depends only on the recompiled runtime and OpenBIOS booting it:
 *   - draws a title, a moving bar and a frame counter (execution),
 *   - lights one box per pressed pad button (controller),
 *   - plays a square-wave tone for the first second and while X is held (audio).
 */
#include <stdint.h>

#define REG32(a) (*(volatile uint32_t *)(a))
#define REG16(a) (*(volatile uint16_t *)(a))
#define REG8(a)  (*(volatile uint8_t *)(a))

#define GP0        REG32(0x1F801810)
#define GP1        REG32(0x1F801814)
#define I_STAT     REG32(0x1F801070)
#define I_MASK     REG32(0x1F801074)
#define JOY_DATA   REG8(0x1F801040)
#define JOY_STAT   REG32(0x1F801044)
#define JOY_MODE   REG16(0x1F801048)
#define JOY_CTRL   REG16(0x1F80104A)
#define JOY_BAUD   REG16(0x1F80104E)

#define SPU_VOICE0(r) REG16(0x1F801C00 + (r))
#define SPU_MAIN_L    REG16(0x1F801D80)
#define SPU_MAIN_R    REG16(0x1F801D82)
#define SPU_KEY_ON    REG16(0x1F801D88)
#define SPU_KEY_OFF   REG16(0x1F801D8C)
#define SPU_ADDR      REG16(0x1F801DA6)
#define SPU_FIFO      REG16(0x1F801DA8)
#define SPU_CNT       REG16(0x1F801DAA)
#define SPU_XFER_CTRL REG16(0x1F801DAC)
#define SPU_STAT      REG16(0x1F801DAE)

#define PAD_CROSS (1u << 14)

void *memset(void *dst, int value, unsigned long n)
{
    uint8_t *p = dst;
    while (n--) *p++ = (uint8_t)value;
    return dst;
}

void *memcpy(void *dst, const void *src, unsigned long n)
{
    uint8_t *d = dst;
    const uint8_t *s = src;
    while (n--) *d++ = *s++;
    return dst;
}

static void gpu_wait(void)
{
    while (!(GP1 & (1u << 26))) { }
}

static void gp0(uint32_t word) { GP0 = word; }

static uint32_t rgb(unsigned r, unsigned g, unsigned b)
{
    return (b << 16) | (g << 8) | r;
}

static void fill(int x, int y, int w, int h, uint32_t color)
{
    gpu_wait();
    gp0(0x02000000u | color);
    gp0(((uint32_t)y << 16) | (uint32_t)x);
    gp0(((uint32_t)h << 16) | (uint32_t)w);
}

static void rect(int x, int y, int w, int h, uint32_t color)
{
    gpu_wait();
    gp0(0x60000000u | color);
    gp0(((uint32_t)(y & 0xFFFF) << 16) | (uint32_t)(x & 0xFFFF));
    gp0(((uint32_t)h << 16) | (uint32_t)w);
}

/* 5x7 glyphs, one byte per row, bit 4 = leftmost column. */
static const char k_chars[] = "ACDEFIMNOPRSTUX0123456789";
static const uint8_t k_glyphs[][7] = {
    {0x0E, 0x11, 0x11, 0x1F, 0x11, 0x11, 0x11}, /* A */
    {0x0E, 0x11, 0x10, 0x10, 0x10, 0x11, 0x0E}, /* C */
    {0x1E, 0x11, 0x11, 0x11, 0x11, 0x11, 0x1E}, /* D */
    {0x1F, 0x10, 0x10, 0x1E, 0x10, 0x10, 0x1F}, /* E */
    {0x1F, 0x10, 0x10, 0x1E, 0x10, 0x10, 0x10}, /* F */
    {0x0E, 0x04, 0x04, 0x04, 0x04, 0x04, 0x0E}, /* I */
    {0x11, 0x1B, 0x15, 0x15, 0x11, 0x11, 0x11}, /* M */
    {0x11, 0x19, 0x15, 0x13, 0x11, 0x11, 0x11}, /* N */
    {0x0E, 0x11, 0x11, 0x11, 0x11, 0x11, 0x0E}, /* O */
    {0x1E, 0x11, 0x11, 0x1E, 0x10, 0x10, 0x10}, /* P */
    {0x1E, 0x11, 0x11, 0x1E, 0x14, 0x12, 0x11}, /* R */
    {0x0F, 0x10, 0x10, 0x0E, 0x01, 0x01, 0x1E}, /* S */
    {0x1F, 0x04, 0x04, 0x04, 0x04, 0x04, 0x04}, /* T */
    {0x11, 0x11, 0x11, 0x11, 0x11, 0x11, 0x0E}, /* U */
    {0x11, 0x11, 0x0A, 0x04, 0x0A, 0x11, 0x11}, /* X */
    {0x0E, 0x11, 0x13, 0x15, 0x19, 0x11, 0x0E}, /* 0 */
    {0x04, 0x0C, 0x04, 0x04, 0x04, 0x04, 0x0E}, /* 1 */
    {0x0E, 0x11, 0x01, 0x02, 0x04, 0x08, 0x1F}, /* 2 */
    {0x1F, 0x02, 0x04, 0x02, 0x01, 0x11, 0x0E}, /* 3 */
    {0x02, 0x06, 0x0A, 0x12, 0x1F, 0x02, 0x02}, /* 4 */
    {0x1F, 0x10, 0x1E, 0x01, 0x01, 0x11, 0x0E}, /* 5 */
    {0x06, 0x08, 0x10, 0x1E, 0x11, 0x11, 0x0E}, /* 6 */
    {0x1F, 0x01, 0x02, 0x04, 0x08, 0x08, 0x08}, /* 7 */
    {0x0E, 0x11, 0x11, 0x0E, 0x11, 0x11, 0x0E}, /* 8 */
    {0x0E, 0x11, 0x11, 0x0F, 0x01, 0x02, 0x0C}, /* 9 */
};

static int glyph_index(char c)
{
    for (int i = 0; k_chars[i]; i++)
        if (k_chars[i] == c) return i;
    return -1;
}

static void text(int x, int y, int scale, const char *s, uint32_t color)
{
    for (; *s; s++, x += 6 * scale) {
        int g = glyph_index(*s);
        if (g < 0) continue;
        for (int row = 0; row < 7; row++)
            for (int col = 0; col < 5; col++)
                if (k_glyphs[g][row] & (0x10 >> col))
                    rect(x + col * scale, y + row * scale, scale, scale, color);
    }
}

static void number(int x, int y, int scale, uint32_t value, uint32_t color)
{
    char buf[11];
    int n = 10;
    buf[n] = 0;
    do { buf[--n] = (char)('0' + value % 10); value /= 10; } while (value && n);
    text(x, y, scale, buf + n, color);
}

static void gpu_init(void)
{
    GP1 = 0x00000000;                         /* reset */
    GP1 = 0x08000001;                         /* 320x240, NTSC, 15-bit */
    GP1 = 0x06000000 | 0x260 | (0xC60 << 12); /* horizontal range */
    GP1 = 0x07000000 | 0x010 | (0x100 << 10); /* vertical range */
    GP1 = 0x05000000;                         /* display start (0,0) */
    gpu_wait();
    gp0(0xE1000400);                          /* draw to display area allowed */
    GP1 = 0x03000000;                         /* display on */
}

static void draw_area(int ybase)
{
    gpu_wait();
    gp0(0xE3000000 | ((uint32_t)ybase << 10));
    gp0(0xE4000000 | 319 | ((uint32_t)(ybase + 239) << 10));
    gp0(0xE5000000 | ((uint32_t)ybase << 11));
}

static void wait_vblank(void)
{
    while (!(I_STAT & 1u)) { }
    I_STAT = ~1u;
}

static uint8_t sio_exchange(uint8_t out)
{
    JOY_DATA = out;
    for (int t = 0; t < 4000 && !(JOY_STAT & 2u); t++) { }
    uint8_t in = JOY_DATA;
    for (volatile int d = 0; d < 200; d++) { }
    return in;
}

static uint16_t pad_read(uint8_t *id)
{
    JOY_MODE = 0x000D;
    JOY_BAUD = 0x0088;
    JOY_CTRL = 0x0003;                  /* TX on, select port 1 */
    for (volatile int d = 0; d < 500; d++) { }
    (void)sio_exchange(0x01);
    *id = sio_exchange(0x42);
    (void)sio_exchange(0x00);
    uint8_t lo = sio_exchange(0x00);
    uint8_t hi = sio_exchange(0x00);
    JOY_CTRL = 0x0010;                  /* acknowledge, deselect */
    I_STAT = ~(1u << 7);
    if ((*id & 0x0F) == 0x0F) return 0;
    return (uint16_t)~(lo | (hi << 8));
}

static void spu_wait_idle(void)
{
    for (int t = 0; t < 100000 && (SPU_STAT & (1u << 10)); t++) { }
}

static void spu_init(void)
{
    /* One 16-byte PS-ADPCM block: filter 0, shift 0, loop start + end + repeat,
     * 14 samples at +0x4000 then 14 at -0x4000 (a square wave). */
    static const uint8_t block[16] = {
        0x00, 0x07, 0x44, 0x44, 0x44, 0x44, 0x44, 0x44,
        0x44, 0xCC, 0xCC, 0xCC, 0xCC, 0xCC, 0xCC, 0xCC,
    };
    SPU_CNT = 0xC000;                   /* enable, unmute, transfers stopped */
    spu_wait_idle();
    SPU_XFER_CTRL = 0x0004;
    SPU_ADDR = 0x1000 / 8;
    for (int i = 0; i < 16; i += 2)
        SPU_FIFO = (uint16_t)(block[i] | (block[i + 1] << 8));
    SPU_CNT = 0xC010;                   /* manual write */
    spu_wait_idle();
    SPU_CNT = 0xC000;
    spu_wait_idle();

    SPU_MAIN_L = 0x3FFF;
    SPU_MAIN_R = 0x3FFF;
    SPU_VOICE0(0x00) = 0x1800;          /* volume left */
    SPU_VOICE0(0x02) = 0x1800;          /* volume right */
    SPU_VOICE0(0x04) = 0x0400;          /* 11025 Hz: a 394 Hz tone */
    SPU_VOICE0(0x06) = 0x1000 / 8;      /* start address */
    SPU_VOICE0(0x08) = 0x000F;          /* fastest attack, sustain level max */
    SPU_VOICE0(0x0A) = 0x1FC0;          /* sustain held, fastest release */
    SPU_VOICE0(0x0E) = 0x1000 / 8;      /* repeat address */
}

int main(void)
{
    I_MASK = 0;
    I_STAT = 0;
    gpu_init();
    spu_init();

    uint32_t frame = 0;
    int tone_on = 0;
    uint8_t pad_id = 0xFF;

    for (;;) {
        uint16_t pad = pad_read(&pad_id);
        int ybase = (frame & 1u) ? 256 : 0;
        draw_area(ybase);
        fill(0, ybase, 320, 240, rgb(16, 24, 72));

        text(28, 16, 2, "PSXRECOMP ANDROID", rgb(255, 255, 255));
        text(118, 36, 2, "TEST", rgb(255, 210, 80));

        int bar = (int)(frame % 260);
        rect(20, 70, 280, 12, rgb(40, 48, 110));
        rect(20 + bar, 70, 20, 12, rgb(90, 220, 255));

        text(20, 98, 2, "FRAME", rgb(200, 200, 220));
        number(90, 98, 2, frame, rgb(255, 255, 255));

        text(20, 128, 2, "PAD", rgb(200, 200, 220));
        rect(70, 128, 14, 14, ((pad_id & 0x0F) == 0x0F) ? rgb(200, 40, 40) : rgb(40, 200, 80));
        for (int b = 0; b < 16; b++) {
            int x = 20 + (b % 8) * 36;
            int y = 152 + (b / 8) * 26;
            rect(x, y, 30, 20, (pad & (1u << b)) ? rgb(80, 240, 120) : rgb(50, 56, 90));
        }

        int want_tone = frame < 60 || (pad & PAD_CROSS);
        if (want_tone && !tone_on) { SPU_KEY_ON = 1; tone_on = 1; }
        if (!want_tone && tone_on) { SPU_KEY_OFF = 1; tone_on = 0; }
        text(20, 210, 2, "SOUND", rgb(200, 200, 220));
        rect(90, 210, 14, 14, tone_on ? rgb(255, 200, 60) : rgb(50, 56, 90));

        wait_vblank();
        GP1 = 0x05000000 | ((uint32_t)ybase << 10);
        frame++;
    }
}
