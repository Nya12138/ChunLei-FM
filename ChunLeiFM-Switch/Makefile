#---------------------------------------------------------------------------------
# 春雷收音机 · Nintendo Switch 自制程序（NRO / devkitPro libnx + SDL2）
#---------------------------------------------------------------------------------
.SUFFIXES:

ifeq ($(strip $(DEVKITPRO)),)
$(error "请先设置 DEVKITPRO 环境变量，例如：export DEVKITPRO=/opt/devkitpro")
endif

TOPDIR ?= $(CURDIR)
include $(DEVKITPRO)/libnx/switch_rules

#---------------------------------------------------------------------------------
# 目标与目录
#---------------------------------------------------------------------------------
TARGET      := chunleifm
BUILD       := build
SOURCES     := source source/core source/player source/ui
DATA        :=
INCLUDES    := source
ROMFS       := romfs

APP_TITLE   := 春雷收音机
APP_AUTHOR  := Nya
APP_VERSION := 1.0.0
ICON        := icon.jpg

#---------------------------------------------------------------------------------
# 编译器选项
#---------------------------------------------------------------------------------
PORTDIR := $(DEVKITPRO)/portlibs/switch
NXDIR   := $(DEVKITPRO)/libnx

ARCH    := -march=armv8-a+crc+crypto -mtune=cortex-a57 -mtp=soft -fPIE

CFLAGS  := -g -Wall -O2 -ffunction-sections $(ARCH) -D__SWITCH__ \
           -I$(CURDIR)/source \
           -I$(PORTDIR)/include \
           -I$(PORTDIR)/include/SDL2 \
           -I$(PORTDIR)/include/freetype2 \
           -I$(NXDIR)/include

CXXFLAGS := $(CFLAGS) -std=c++17 -fno-rtti
ASFLAGS  := -g $(ARCH)
LDFLAGS  := -specs=$(NXDIR)/switch.specs -g $(ARCH) -Wl,-Map,$(notdir $*.map)

LIBS    := -Wl,--start-group \
           -lSDL2_ttf -lSDL2 \
           -lfreetype -lharfbuzz -lpng -lbz2 -lz \
           -lmpg123 \
           -lavformat -lavcodec -lswresample -lavutil -ldav1d \
           -lcurl -lmbedtls -lmbedx509 -lmbedcrypto \
           -lnx -lEGL -lglapi -ldrm_nouveau \
           -lpthread -lm -lstdc++ \
           -Wl,--end-group

LIBDIRS := $(PORTDIR) $(NXDIR)

#---------------------------------------------------------------------------------
ifneq ($(BUILD),$(notdir $(CURDIR)))
#---------------------------------------------------------------------------------

export OUTPUT   := $(CURDIR)/$(TARGET)
export TOPDIR   := $(CURDIR)

export VPATH    := $(foreach dir,$(SOURCES),$(CURDIR)/$(dir)) $(foreach dir,$(DATA),$(CURDIR)/$(dir))

export DEPSDIR  := $(CURDIR)/$(BUILD)

CFILES      := $(foreach dir,$(SOURCES),$(notdir $(wildcard $(dir)/*.c)))
CPPFILES    := $(foreach dir,$(SOURCES),$(notdir $(wildcard $(dir)/*.cpp)))
SFILES      := $(foreach dir,$(SOURCES),$(notdir $(wildcard $(dir)/*.s)))
BINFILES    := $(foreach dir,$(DATA),$(notdir $(wildcard $(dir)/*.*)))

export LD := $(CXX)

export OFILES_BIN := $(addsuffix .o,$(BINFILES))
export OFILES_SRC := $(CPPFILES:.cpp=.o) $(CFILES:.c=.o) $(SFILES:.s=.o)
export OFILES      := $(OFILES_BIN) $(OFILES_SRC)
export HFILES_BIN  := $(addsuffix .h,$(subst .,_,$(BINFILES)))

export INCLUDE   := $(foreach dir,$(INCLUDES),-I$(CURDIR)/$(dir)) \
                    $(foreach dir,$(LIBDIRS),-I$(dir)/include) \
                    -I$(CURDIR)/$(BUILD)

export LIBPATHS  := $(foreach dir,$(LIBDIRS),-L$(dir)/lib)

ifeq ($(strip $(ICON)),)
	export APP_ICON := $(CURDIR)/icon.jpg
else
	export APP_ICON := $(CURDIR)/$(ICON)
endif

export NROFLAGS += --icon=$(APP_ICON)
export NROFLAGS += --nacp=$(CURDIR)/$(TARGET).nacp

ifneq ($(ROMFS),)
	export NROFLAGS += --romfsdir=$(CURDIR)/$(ROMFS)
endif

.PHONY: $(BUILD) clean all

#---------------------------------------------------------------------------------
all: $(BUILD)

$(BUILD):
	@[ -d $@ ] || mkdir -p $@
	@$(MAKE) --no-print-directory -C $(BUILD) -f $(CURDIR)/Makefile

clean:
	@echo clean ...
	@rm -fr $(BUILD) $(TARGET).nro $(TARGET).nacp $(TARGET).elf $(TARGET).lst $(TARGET).map

#---------------------------------------------------------------------------------
else
.PHONY: all

DEPENDS := $(OFILES:.o=.d)

all: $(OUTPUT).nro

$(OUTPUT).nro: $(OUTPUT).elf $(OUTPUT).nacp

$(OUTPUT).elf: $(OFILES)

$(OFILES_SRC): $(HFILES_BIN)

-include $(DEPENDS)
endif
