<template>
  <div class="w-full max-w-xl mx-auto bg-base-200 p-6 rounded-xl shadow-md">
    <!-- 새로고침 -->
    <div class="flex justify-end items-center gap-2 mb-2">
      <button class="btn btn-sm" @click="refreshChat">새로고침</button>
      <span class="text-sm opacity-60">({{ refreshCount }}/{{ refreshLimit }})</span>
    </div>

    <!-- 로딩 -->
    <div v-if="loading" class="flex flex-col items-center my-10">
      <span class="loading loading-spinner loading-lg"></span>
      <p class="mt-4">채팅 내역을 불러오는 중입니다…</p>
    </div>

    <!-- 메시지 -->
    <div v-else class="flex flex-col gap-3 max-h-96 overflow-y-auto">
      <div v-for="(m,i) in messages" :key="i" class="chat chat-start">
        <div class="chat-header">독케익</div>
        <div class="chat-bubble whitespace-pre-wrap break-words">
          <template v-for="(part, index) in m" :key="index">
            <img v-if="part.url" :src="part.url" :alt="part.text" class="inline-block h-7 w-7 align-middle object-contain"
                 referrerpolicy="no-referrer" loading="lazy" @error="part.url = null" />
            <template v-else>{{ part.text }}</template>
          </template>
        </div>
      </div>

      <!-- 안내 -->
      <p v-if="messages.length===0" class="text-center text-warning mt-6">
        채팅 내역이 없습니다. 새로고침해 보세요!
      </p>
      <p v-else-if="messages.length<5" class="text-center text-warning mt-6">
        채팅이 부족합니다. 새로고침해 보세요!
      </p>
    </div>
  </div>
</template>

<script setup>
import { ref, onMounted } from 'vue';
import api from '@/api';

const messages      = ref([]);
const loading       = ref(true);
const refreshCount  = ref(0);
const refreshLimit  = 5;

function splitMessages(rows) {
  return rows.map(row => {
    const content = typeof row === 'string' ? row : row.content;
    return content.split(/(\{:[^{}]{1,100}:\})/).filter(Boolean).map(text => {
      const code = text.startsWith('{:') && text.endsWith(':}') ? text.slice(2, -2) : '';
      const url = code && row.emojis?.[code];
      const trusted = typeof url === 'string' && /^https:\/\/[a-z0-9.-]+\.pstatic\.net\//i.test(url);
      return { text, url: trusted ? url : null };
    });
  });
}

async function fetchChat(){
  loading.value = true;
  try{
    const { data } = await api.get('/api/chat/history', { params: { includeEmojis: true } });
    messages.value = Array.isArray(data) ? splitMessages(data) : [];
  }catch(e){ console.error(e);}
  finally{ loading.value=false; }
}
async function refreshChat(){
  if(refreshCount.value >= refreshLimit){
    alert('새로고침이 너무 잦습니다. 잠시 후 다시!');
    return;
  }
  refreshCount.value++;
  await fetchChat();
}

onMounted(fetchChat);
</script>
