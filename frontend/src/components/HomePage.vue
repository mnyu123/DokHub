<template>
  <main class="container mx-auto px-4 sm:px-6 lg:px-12 space-y-6 lg:space-y-10 py-5 lg:py-8">
    <LiveStatus />

    <ChannelSlider :clips="highlights" :loading="firstLoading" />

    <CustomLinksSlider />

    <ClickAnalyticsCard />

    <TabNavigation :selectedTab="selectedTab" @update:tab="selectedTab=$event" />

    <ChannelList
      :selectedTab="selectedTab"
      :firstChannels="firstChannels"
      :firstLoading="firstLoading"
      :firstError="firstError"
      @retry="loadFirstChannels"
      :excludedVideoIds="selectedTab === 'clip' ? sliderVideoIds : []"
      :key="selectedTab"
    />
  </main>
</template>

<script setup>
import { selectHighlights, CHANNEL_BATCH_SIZE } from './clipRanking'
import { ref, computed, onMounted, onBeforeUnmount } from 'vue'
import api from '@/api'
import TabNavigation      from './TabNavigation.vue'
import LiveStatus         from './LiveStatus.vue'
import ChannelSlider      from './ChannelSlider.vue'
import CustomLinksSlider  from './CustomLinksSlider.vue'
import ClickAnalyticsCard from './ClickAnalyticsCard.vue'
import ChannelList        from './ChannelList.vue'

const selectedTab = ref('clip')
const firstChannels = ref([])
const highlights = computed(() => selectHighlights(firstChannels.value))
const sliderVideoIds = computed(() => highlights.value.map(clip => clip.videoId))
const firstLoading = ref(true)
const firstError = ref(false)
const controller = new AbortController()

// 신규 클립과 클립 목록이 같은 채널 묶음을 사용합니다.
async function loadFirstChannels() {
  firstLoading.value = true
  firstError.value = false
  try {
    const { data } = await api.get('/api/channels/clip', {
      params: { page: 0, size: CHANNEL_BATCH_SIZE }, signal: controller.signal
    })
    firstChannels.value = Array.isArray(data) ? data : []
  } catch (error) {
    if (!controller.signal.aborted) firstError.value = true
  } finally {
    firstLoading.value = false
  }
}

onMounted(loadFirstChannels)
onBeforeUnmount(() => controller.abort())
</script>
