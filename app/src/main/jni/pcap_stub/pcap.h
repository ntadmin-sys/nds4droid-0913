/* Minimal libpcap stub for Android: only enough to satisfy the WiFi
   emulation code.  Real capture is unavailable on Android, so every
   function fails gracefully. */
#ifndef PCAP_STUB_H
#define PCAP_STUB_H

#include <stdint.h>
#include <sys/time.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef unsigned char u_char;
typedef unsigned int bpf_u_int32;

typedef struct pcap pcap_t;

struct pcap_addr {
	struct pcap_addr *next;
	void *addr;
	void *netmask;
	void *broadaddr;
	void *dstaddr;
};

struct pcap_if {
	struct pcap_if *next;
	char *name;
	char *description;
	struct pcap_addr *addresses;
	bpf_u_int32 flags;
};

typedef struct pcap_if pcap_if_t;

struct pcap_pkthdr {
	struct timeval ts;
	bpf_u_int32 caplen;
	bpf_u_int32 len;
};

typedef void (*pcap_handler)(u_char *user, const struct pcap_pkthdr *h, const u_char *bytes);

#define PCAP_ERRBUF_SIZE 256
#define PCAP_OPENFLAG_PROMISCUOUS 1
#define PCAP_OPENFLAG_DATATX_UDP 2
#define PCAP_OPENFLAG_NOCAPTURE_RPCAP 4
#define PCAP_OPENFLAG_NOCAPTURE_LOCAL 8
#define PCAP_OPENFLAG_MAX_RESPONSIVENESS 16

int pcap_findalldevs(pcap_if_t **alldevs, char *errbuf);
void pcap_freealldevs(pcap_if_t *alldevs);
pcap_t *pcap_open_live(const char *device, int snaplen, int promisc, int to_ms, char *errbuf);
void pcap_close(pcap_t *p);
int pcap_setnonblock(pcap_t *p, int nonblock, char *errbuf);
int pcap_sendpacket(pcap_t *p, const u_char *buf, int size);
int pcap_dispatch(pcap_t *p, int cnt, pcap_handler callback, u_char *user);
void pcap_breakloop(pcap_t *p);
char *pcap_geterr(pcap_t *p);
const char *pcap_lib_version(void);

#ifdef __cplusplus
}
#endif

#endif
